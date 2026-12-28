package it.adrian.code.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import com.zerodeplibs.webpush.PushSubscription;
import com.zerodeplibs.webpush.VAPIDKeyPair;
import com.zerodeplibs.webpush.VAPIDKeyPairs;
import com.zerodeplibs.webpush.httpclient.StandardHttpClientRequestPreparer;
import com.zerodeplibs.webpush.key.PrivateKeySources;
import com.zerodeplibs.webpush.key.PublicKeySources;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.web.exception.ApiException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;

/** Optional device subscriptions. Provider I/O is isolated from chat requests and signaling. */
@Service
@Slf4j
public class WebPushService {
    public record DirectMessage(String recipientId, String senderId) {}
    public record ContactRequest(String recipientId, String senderId) {}
    public record SignIn(String owner, String newFamily) {}
    enum Kind { MESSAGE, CALL, REQUEST, LOGIN, GARDEN }

    private static final int MAX_DEVICES = 8;
    private static final Set<String> PROVIDERS = Set.of("fcm.googleapis.com", "updates.push.services.mozilla.com",
            "push.services.mozilla.com", "web.push.apple.com", "push.apple.com");
    private final MongoCollection<Document> devices;
    private final MongoCollection<Document> accounts;
    private final MongoCollection<Document> sessions;
    private final DirectStateRepository state;
    private final ObjectMapper json;
    private final VAPIDKeyPair keys;
    private final String subject;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), new ThreadPoolExecutor.DiscardOldestPolicy());

    public WebPushService(MongoDatabase db, DirectStateRepository state, ObjectMapper json,
                          @Value("${APHRODITE_PUSH_SUBJECT:}") String subject,
                          @Value("${APHRODITE_PUSH_PUBLIC_KEY:}") String publicKey,
                          @Value("${APHRODITE_PUSH_PRIVATE_KEY:}") String privateKey) {
        this.devices = db.getCollection("browser_push");
        this.accounts = db.getCollection(CollectionNames.USERS);
        this.sessions = db.getCollection(CollectionNames.REFRESH_TOKENS);
        this.state = state;
        this.json = json;
        this.subject = subject;
        workers.allowCoreThreadTimeOut(true);
        if (subject.isBlank() && publicKey.isBlank() && privateKey.isBlank()) {
            keys = null;
            return;
        }
        if (!subject.matches("^(mailto:|https://)\\S+$") || privateKey.isBlank() || publicKey.isBlank()) {
            throw new IllegalStateException("Configure all three APHRODITE_PUSH_* variables or leave them empty");
        }
        keys = VAPIDKeyPairs.of(PrivateKeySources.ofPKCS8Bytes(Base64.getDecoder().decode(privateKey)),
                PublicKeySources.ofX509Bytes(Base64.getDecoder().decode(publicKey)));
        devices.createIndex(Indexes.ascending("owner"));
        devices.createIndex(Indexes.ascending("updated"), new IndexOptions().expireAfter(90L, TimeUnit.DAYS));
    }

    public String publicKey() {
        return keys == null ? "" : Base64.getUrlEncoder().withoutPadding()
                .encodeToString(keys.extractPublicKeyInUncompressedForm());
    }

    static boolean provider(String raw) {
        if (raw == null || raw.length() > 2048) return false;
        try {
            URI uri = URI.create(raw);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && uri.getPort() == -1 && uri.getUserInfo() == null
                    && uri.getFragment() == null && host != null && uri.getPath().length() > 1
                    && (PROVIDERS.contains(host) || host.endsWith(".notify.windows.com")
                    || host.endsWith(".push.apple.com") || host.endsWith(".push.services.mozilla.com"));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public void subscribe(String owner, PushSubscription sub, String lang) {
        subscribe(owner, sub, lang, null);
    }

    public void subscribe(String owner, PushSubscription sub, String lang, String family) {
        if (keys == null) throw ApiException.badRequest("Push is not configured");
        if (sub == null || !provider(sub.getEndpoint()) || sub.getKeys() == null ||
                !validBytes(sub.getKeys().getP256dh(), 65) || !validBytes(sub.getKeys().getAuth(), 16)) {
            throw ApiException.badRequest("Unsupported subscription");
        }
        try {
            request(sub, new byte[]{0}, false);
        } catch (RuntimeException ex) {
            throw ApiException.badRequest("Invalid subscription keys");
        }
        String endpoint = sub.getEndpoint();
        if (devices.find(eq("_id", endpoint)).first() == null && devices.countDocuments(eq("owner", owner)) >= MAX_DEVICES) {
            throw ApiException.tooMany("Too many registered browsers");
        }
        Document row = new Document("_id", endpoint).append("owner", owner).append("family_id", family)
                .append("p256dh", sub.getKeys().getP256dh()).append("auth", sub.getKeys().getAuth())
                .append("lang", "ru".equals(lang) || "en".equals(lang) ? lang : "it")
                .append("updated", new Date());
        devices.replaceOne(eq("_id", endpoint), row, new ReplaceOptions().upsert(true));
    }

    private static boolean validBytes(String input, int length) {
        try {
            return input != null && input.length() < 128 && Base64.getUrlDecoder().decode(input).length == length;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public void unsubscribe(String owner, String endpoint) {
        devices.deleteOne(and(eq("owner", owner), eq("_id", endpoint)));
    }

    @EventListener
    public void message(DirectMessage event) {
        schedule(event.recipientId(), event.senderId(), Kind.MESSAGE);
    }

    @EventListener
    public void opportunity(NativePushService.GardenAlert event) {
        schedule(event.recipient(),null,Kind.GARDEN);
    }

    @EventListener
    public void requestReceived(ContactRequest event) {
        schedule(event.recipientId(), event.senderId(), Kind.REQUEST);
    }

    @EventListener
    public void signedIn(SignIn event) {
        if (keys == null || workers.isShutdown()) return;
        workers.execute(() -> {
            try {
                var previous = and(eq("owner", event.owner()), ne("family_id", event.newFamily()));
                for (Document row : devices.find(previous).limit(MAX_DEVICES)) send(row, null, Kind.LOGIN);
            } catch (RuntimeException unavailable) {
                log.warn("Sign-in notification unavailable");
            }
        });
    }

    public void call(String recipientId, String callerId, String callId) {
        schedule(recipientId, callerId, Kind.CALL);
    }

    private void schedule(String owner, String peer, Kind kind) {
        if (keys == null || owner.equals(peer) || workers.isShutdown()) return;
        workers.execute(() -> {
            try {
                if (kind != Kind.CALL && peer != null && state.isMuted(owner, peer)) return;
                if (kind == Kind.REQUEST && accounts.countDocuments(and(eq("_id", owner),
                        eq("contact_requests", peer), ne("enemies", peer))) == 0) return;
                for (Document row : devices.find(eq("owner", owner)).limit(MAX_DEVICES)) send(row, peer, kind);
            } catch (RuntimeException unavailable) {
                log.warn("Push device lookup unavailable");
            }
        });
    }

    HttpRequest request(PushSubscription device, byte[] payload, boolean call) {
        var builder = StandardHttpClientRequestPreparer.getBuilder().pushSubscription(device)
                .vapidJWTSubject(subject).vapidJWTExpiresAfter(15, TimeUnit.MINUTES)
                .pushMessage(payload).ttl(call ? 25 : 3600, TimeUnit.SECONDS);
        if (call) builder.urgencyHigh();
        return builder.build(keys).toRequestBuilder().timeout(Duration.ofSeconds(7)).build();
    }

    static Map<String, String> payload(Kind kind, String peer, String lang) {
        if (kind == Kind.GARDEN) return Map.of("kind", "garden", "lang", lang);
        if (kind == Kind.LOGIN) return Map.of("kind", "login", "lang", lang);
        if (kind == Kind.REQUEST) return Map.of("kind", "request", "lang", lang);
        return Map.of("kind", kind == Kind.CALL ? "call" : "message", "peer", peer, "lang", lang);
    }

    private void send(Document row, String peer, Kind kind) {
        String endpoint = row.getString("_id");
        if (!provider(endpoint)) return;
        // A notification may still be queued after sign-out on another replica.
        String family = row.getString("family_id");
        if (family == null || sessions.find(and(eq("user_id", row.getString("owner")), eq("family_id", family),
                it.adrian.code.repository.RefreshTokenRepository.live())).projection(new Document("_id", 1)).first() == null) {
            devices.deleteOne(and(eq("_id", endpoint), eq("updated", row.getDate("updated"))));
            return;
        }
        try {
            PushSubscription device = new PushSubscription();
            device.setEndpoint(endpoint);
            PushSubscription.Keys data = new PushSubscription.Keys();
            data.setAuth(row.getString("auth"));
            data.setP256dh(row.getString("p256dh"));
            device.setKeys(data);
            // Do not include chat content, contact names, session data or SDP in push messages.
            byte[] payload = json.writeValueAsBytes(payload(kind, peer, row.getString("lang")));
            int status = http.send(request(device, payload, kind == Kind.CALL),
                    HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 404 || status == 410) {
                devices.deleteOne(and(eq("_id", endpoint), eq("updated", row.getDate("updated"))));
            } else if (status >= 400) {
                log.warn("Push provider returned HTTP {}", status);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (Exception failed) {
            log.warn("Browser push not delivered");
        }
    }

    @PreDestroy
    void close() {
        workers.shutdownNow();
    }
}
