package it.adrian.code.signaling;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Sorts;
import it.adrian.code.config.AphroditeProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.lte;
import static com.mongodb.client.model.Updates.set;

/**
 * LiveKit's room-scoped JWT and RoomService protocols. The API secret never
 * leaves this process. A seat id identifies one browser for one room visit.
 */
@Service
@Slf4j
public class LiveKitGateway {
    private static final long GRANT_SECONDS = 40;
    private static final long CHECK_MS = 8_000;
    private final String url;
    private final String key;
    private final int capacity;
    private final URI removeEndpoint;
    private final Algorithm signing;
    private final HttpClient http;
    private final ObjectMapper json;
    private final RoomVideoService video;
    private final MongoCollection<Document> tickets;

    public LiveKitGateway(@Value("${APHRODITE_SFU_URL:}") String url,
                          @Value("${APHRODITE_SFU_API_URL:}") String api,
                          @Value("${APHRODITE_SFU_KEY:}") String key,
                          @Value("${APHRODITE_SFU_SECRET:}") String secret,
                          @Value("${APHRODITE_SFU_CAPACITY:24}") int capacity,
                          AphroditeProperties props, RoomVideoService video,
                          MongoDatabase database, ObjectMapper json) {
        this.url = url;
        this.key = key;
        this.video = video;
        this.json = json;
        if (url.isBlank() && key.isBlank() && secret.isBlank() && api.isBlank()) {
            this.capacity = 6;
            this.removeEndpoint = null;
            this.signing = null;
            this.tickets = null;
            this.http = null;
            return;
        }
        URI ws = URI.create(url);
        boolean loopback = "localhost".equals(ws.getHost()) || "127.0.0.1".equals(ws.getHost());
        boolean insecure = loopback && !props.getSecurity().isRequireTls();
        if (!origin(ws) || !("wss".equals(ws.getScheme()) || insecure && "ws".equals(ws.getScheme()))
                || key.isBlank() || secret.length() < 32 || capacity < 7 || capacity > 64) {
            throw new IllegalStateException("Configure the SFU origin, API key, secret and capacity (7–64)");
        }
        URI base = URI.create(api.isBlank() ? url.replaceFirst("^ws", "http") : api);
        if (!origin(base) || !("https".equals(base.getScheme()) || insecure && "http".equals(base.getScheme()))) {
            throw new IllegalStateException("Invalid SFU management origin");
        }
        this.capacity = capacity;
        this.removeEndpoint = base.resolve("/twirp/livekit.RoomService/RemoveParticipant");
        this.signing = Algorithm.HMAC256(secret);
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        this.tickets = database.getCollection("sfu_grants");
        tickets.createIndex(Indexes.ascending("checkAt"));
    }

    private static boolean origin(URI url) {
        return url.getHost() != null && url.getUserInfo() == null && url.getQuery() == null
                && url.getFragment() == null && url.getPath().isEmpty() && url.getPort() <= 65535;
    }

    public int capacity() { return capacity; }
    public boolean enabled() { return signing != null; }

    /** Restrict connect-src to the configured browser endpoint, never the management API. */
    public String allowedOrigins() {
        return enabled() ? " " + url + " " + url.replaceFirst("^ws", "http") : "";
    }

    private String room(String group) { return "aphrodite-" + group; }

    private String sign(Map<String, Object> grant, String identity, Instant now) {
        var builder = JWT.create().withIssuer(key).withIssuedAt(now)
                .withExpiresAt(now.plusSeconds(GRANT_SECONDS)).withClaim("video", grant);
        if (identity != null) builder.withSubject(identity);
        return builder.sign(signing);
    }

    public Map<String,Object> join(String group, String user) {
        String seat = video.join(group, user, capacity);
        if (!enabled()) return Map.of("session", seat, "capacity", capacity);
        try {
            Instant now = Instant.now();
            String ticket = sign(Map.of("room", room(group), "roomJoin", true,
                    "canPublish", true, "canSubscribe", true, "canPublishData", false), seat, now);
            tickets.insertOne(new Document("_id", seat).append("group", group)
                    .append("checkAt", new Date(System.currentTimeMillis() + CHECK_MS))
                    .append("expires", Date.from(now.plusSeconds(GRANT_SECONDS + 5))));
            return Map.of("session", seat, "capacity", capacity, "sfu", Map.of("url", url, "token", ticket));
        } catch (RuntimeException error) {
            video.leave(group, user, seat);
            throw error;
        }
    }

    // JWT expiration limits initial admission only. Keep enforcing the database
    // lease server-side even if a tab stops polling, or a member is removed.
    @Scheduled(fixedDelay = 2000)
    public void reap() {
        if (!enabled()) return;
        Date cutoff = new Date();
        var options = new FindOneAndUpdateOptions().sort(Sorts.ascending("checkAt"));
        for (int i = 0; i < 250; i++) {
            Document row = tickets.findOneAndUpdate(lte("checkAt", cutoff),
                    set("checkAt", new Date(System.currentTimeMillis() + CHECK_MS)), options);
            if (row == null) return;
            String group = row.getString("group");
            String seat = row.getString("_id");
            if (video.hasSeat(group, seat)) continue;
            try {
                String token = sign(Map.of("room", room(group), "roomAdmin", true), null, Instant.now());
                String body = json.writeValueAsString(Map.of("room", room(group), "identity", seat));
                var request = HttpRequest.newBuilder(removeEndpoint).timeout(Duration.ofSeconds(3))
                        .header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build();
                var result = http.send(request, HttpResponse.BodyHandlers.ofString());
                boolean gone = result.statusCode() == 200 || result.statusCode() == 404
                        && "not_found".equals(json.readTree(result.body()).path("code").asText());
                if (gone && row.getDate("expires").before(new Date())) tickets.deleteOne(eq("_id", seat));
                if (!gone) {
                    log.warn("SFU participant cleanup returned status {}, will retry", result.statusCode());
                    return;
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            } catch (java.io.IOException unavailable) {
                log.warn("SFU management endpoint unavailable, will retry");
                return;
            }
        }
    }
}
