package it.adrian.code.service;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import it.adrian.code.repository.CallRepository;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.web.exception.ApiException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;

/** One registration per live session and provider. Provider I/O never runs on signaling threads. */
@Service
@Slf4j
public class NativePushService {
    public record Device(String provider, String token, String lang) {
        @Override public String toString() { return "Device[redacted]"; }
    }
    public record GardenAlert(String recipient) {}
    public record IncomingCall(String recipient, String id) {}
    public record DismissCall(String recipient, String id, boolean answered) {}

    private final MongoCollection<Document> devices, accounts;
    private final RefreshTokenRepository sessions;
    private final DirectStateRepository preferences;
    private final CallRepository calls;
    private final NativePushGateway gateway;
    private final RateLimiter rate;
    private final ThreadPoolExecutor notifications = workers(256);
    private final ThreadPoolExecutor ringing = workers(64);

    public NativePushService(MongoDatabase db, RefreshTokenRepository sessions, DirectStateRepository preferences,
                             CallRepository calls, NativePushGateway gateway, RateLimiter rate) {
        this.sessions = sessions;
        this.preferences = preferences;
        this.calls = calls;
        this.gateway = gateway;
        this.rate = rate;
        accounts = db.getCollection(CollectionNames.USERS);
        devices = db.getCollection(CollectionNames.NATIVE_PUSH);
        if (!capabilities().containsValue(true)) return;
        devices.createIndex(Indexes.ascending("owner", "family_id", "provider"), new IndexOptions().unique(true));
        devices.createIndex(Indexes.ascending("provider", "token"), new IndexOptions().unique(true));
        devices.createIndex(Indexes.ascending("updated"), new IndexOptions().expireAfter(30L, TimeUnit.DAYS));
    }

    private static ThreadPoolExecutor workers(int capacity) {
        var pool = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(capacity),
                new ThreadPoolExecutor.DiscardOldestPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    public Map<String, Boolean> capabilities() {
        return gateway.capabilities();
    }

    private static Bson registration(String owner, String family, String provider) {
        return and(eq("owner", owner), eq("family_id", family), eq("provider", provider));
    }

    public void subscribe(String owner, String family, Device device) {
        if (device == null || !NativePushGateway.validToken(device.provider(), device.token())
                || !capabilities().getOrDefault(device.provider(), false)) {
            throw ApiException.badRequest("Unsupported mobile subscription");
        }
        if (!sessions.active(owner, family)) throw ApiException.unauthorized("Inactive session");
        if (!rate.tryAcquire("native-push:" + owner, 60, 60_000)) throw ApiException.tooMany("Try again later");
        String provider = device.provider();
        String token = normalized(device);
        String lang = "en".equals(device.lang()) || "ru".equals(device.lang()) ? device.lang() : "it";
        // An installation can sign in again after its previous session expired without a logout.
        var existing = devices.find(and(eq("provider", provider), eq("token", token))).first();
        if (existing != null && !family.equals(existing.getString("family_id"))) {
            if (!owner.equals(existing.getString("owner"))
                    && sessions.active(existing.getString("owner"), existing.getString("family_id"))) {
                throw ApiException.badRequest("Mobile subscription unavailable");
            }
            devices.deleteOne(version(existing));
        }
        var row = new Document("owner", owner).append("family_id", family).append("provider", provider)
                .append("token", token).append("lang", lang).append("updated", new Date())
                .append("revision", UUID.randomUUID().toString());
        var filter = registration(owner, family, provider);
        try {
            devices.replaceOne(filter, row, new ReplaceOptions().upsert(true));
        } catch (MongoWriteException conflict) {
            if (conflict.getError().getCategory() == ErrorCategory.DUPLICATE_KEY)
                throw ApiException.badRequest("Mobile subscription unavailable");
            throw conflict;
        }
        if (!sessions.active(owner, family)) {
            devices.deleteOne(and(filter, eq("revision", row.getString("revision"))));
            throw ApiException.unauthorized("Inactive session");
        }
    }

    public void unsubscribe(String owner, String family, Device device) {
        if (device == null || device.provider() == null || !capabilities().containsKey(device.provider()))
            throw ApiException.badRequest("Unsupported provider");
        var filter = registration(owner, family, device.provider());
        if (device.token() != null) filter = and(filter, eq("token", normalized(device)));
        devices.deleteOne(filter);
    }

    private static String normalized(Device device) {
        return "fcm".equals(device.provider()) ? device.token() : device.token().toLowerCase(java.util.Locale.ROOT);
    }

    private static Bson version(Document row) {
        return and(eq("_id", row.get("_id")), eq("revision", row.getString("revision")));
    }

    @EventListener public void message(WebPushService.DirectMessage event) {
        schedule(event.recipientId(), "message", event.senderId(), null, null);
    }

    @EventListener public void contact(WebPushService.ContactRequest event) {
        schedule(event.recipientId(), "request", event.senderId(), null, null);
    }

    @EventListener public void login(WebPushService.SignIn event) {
        schedule(event.owner(), "login", null, null, event.newFamily());
    }

    @EventListener public void garden(GardenAlert event) {
        schedule(event.recipient(), "garden", null, null, null);
    }

    @EventListener public void incoming(IncomingCall event) {
        schedule(event.recipient(), "call", null, event.id(), null);
    }

    @EventListener public void dismiss(DismissCall event) {
        schedule(event.recipient(), event.answered() ? "answered" : "hangup", null, event.id(), null);
    }

    private void schedule(String owner, String kind, String peer, String callId, String skipFamily) {
        var pool = callId == null ? notifications : ringing;
        if (pool.isShutdown() || owner.equals(peer) || !capabilities().containsValue(true)) return;
        pool.execute(() -> {
            try {
                if (peer != null && preferences.isMuted(owner, peer)) return;
                if ("request".equals(kind) && accounts.find(and(eq("_id", owner), eq("contact_requests", peer),
                        ne("enemies", peer))).projection(new Document("_id", 1)).first() == null) return;
                var filter = and(eq("owner", owner), ne("family_id", skipFamily),
                        in("provider", "fcm", "call".equals(kind) ? "voip" : "apns"));
                for (var row : devices.find(filter).limit(16)) {
                    deliver(row, kind, callId);
                    if (Thread.currentThread().isInterrupted()) return;
                }
            } catch (RuntimeException unavailable) {
                log.warn("Native push lookup unavailable");
            }
        });
    }

    void deliver(Document row, String kind, String callId) {
        String owner = row.getString("owner");
        var current = version(row);
        if (!sessions.active(owner, row.getString("family_id"))) {
            devices.deleteOne(current);
            return;
        }
        if (devices.find(current).projection(new Document("_id", 1)).first() == null) return;
        Map<String, String> data;
        if ("call".equals(kind)) {
            var pending = calls.findById(callId).orElse(null);
            if (pending == null || !owner.equals(pending.getString("to"))
                    || !CallRepository.STATUS_PENDING.equals(pending.getString("status"))) return;
            data = Map.of("kind", kind, "callId", callId, "mode", pending.getString("mode"),
                    "expiresAt", Long.toString(calls.ringDeadline(pending)));
        } else {
            data = callId == null ? Map.of("kind", kind) : Map.of("kind", kind, "callId", callId);
        }
        try {
            if (gateway.send(row.getString("provider"), row.getString("token"), row.getString("lang"), data))
                devices.deleteOne(current);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (Exception unavailable) {
            log.warn("Native notification unavailable");
        }
    }

    @PreDestroy
    void close() {
        notifications.shutdownNow();
        ringing.shutdownNow();
    }
}
