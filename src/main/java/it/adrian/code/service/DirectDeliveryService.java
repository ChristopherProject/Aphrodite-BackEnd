package it.adrian.code.service;

import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.MessageRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/**
 * Each browser request owns a single persisted message ID. Replicas compete for a short
 * lease and can recover a crashed worker by retrying the same insert. Terminal records
 * retain only metadata, so a late retry cannot restore a deleted or disappeared message.
 */
@Service
@Slf4j
public class DirectDeliveryService {
    private static final long RETENTION = Duration.ofDays(90).toMillis();
    private final MongoCollection<Document> jobs;
    private final MongoCollection<Document> users;
    private final MessageRepository messages;
    private final ChatService chat;
    private final MessageCryptoService crypto;
    private final RealtimeNotifier events;

    public DirectDeliveryService(MongoDatabase db, MessageRepository messages, ChatService chat,
                                 MessageCryptoService crypto, RealtimeNotifier events) {
        this.jobs = db.getCollection("direct_outbox");
        this.users = db.getCollection(CollectionNames.USERS);
        this.messages = messages;
        this.chat = chat;
        this.crypto = crypto;
        this.events = events;
        jobs.createIndex(Indexes.ascending("availableAt"), new IndexOptions().sparse(true));
        jobs.createIndex(Indexes.ascending("_id.owner", "peer", "status", "dueAt"));
        jobs.createIndex(Indexes.ascending("purgeAt"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
    }

    public record Result(boolean ok, String status, String message_id) {}
    public record ScheduledText(String clientId, String message, long sendAt, int ttlSeconds, String status) {}

    private static Document key(String owner, String request) {
        if (request == null || !request.matches("[A-Za-z0-9_-]{16,80}")) {
            throw ApiException.badRequest("invalid clientId");
        }
        return new Document("owner", owner).append("clientId", request);
    }

    public Result submit(String owner, String peer, String request, String text, String replyTo,
                         Long sendAt, int ttlSeconds) {
        Document id = key(owner, request);
        Document row = jobs.find(eq("_id", id)).first();
        if (row == null) {
            long now = System.currentTimeMillis();
            long due = sendAt == null ? now : sendAt;
            boolean sealed = ChatEnvelopeService.encrypted(text);
            if (text == null || text.isBlank() || text.length() > (sealed ? ChatEnvelopeService.MAX_LENGTH : ChatService.MAX_MESSAGE_LENGTH)
                    || due < now || due > now + Duration.ofDays(365).toMillis()
                    || ttlSeconds != 0 && (ttlSeconds < 10 || ttlSeconds > 604800)) {
                throw ApiException.badRequest("invalid text, schedule or lifetime");
            }
            chat.requireDelivery(owner, peer);
            if (replyTo != null) chat.parent(owner, peer, replyTo);
            String encoded = crypto.encrypt(text);
            if (!sealed && text.equals(encoded)) throw ApiException.internal("could not queue text");
            row = new Document("_id", id).append("peer", peer).append("messageId", new ObjectId().toHexString())
                    .append("content", encoded).append("replyTo", replyTo).append("ttlSeconds", ttlSeconds)
                    .append("dueAt", new Date(due)).append("availableAt", new Date(due)).append("status", "pending")
                    .append("purgeAt", new Date(due + RETENTION));
            try {
                jobs.insertOne(row);
            } catch (MongoException conflict) {
                if (conflict.getCode() != 11000) throw conflict;
                row = jobs.find(eq("_id", id)).first();
            }
        }
        if (row == null || !peer.equals(row.getString("peer"))) throw ApiException.badRequest("clientId already used");
        if (row.containsKey("availableAt") && row.getDate("dueAt").getTime() <= System.currentTimeMillis()) {
            Document claim = claim(eq("_id", id));
            if (claim != null) return deliver(claim);
            row = jobs.find(eq("_id", id)).first();
            if (row == null) throw ApiException.notFound("request removed");
        }
        return result(row.getString("status"), row.getString("messageId"));
    }

    private static Result result(String status, String id) {
        return switch (status) {
            case "pending" -> new Result(true, "scheduled", null);
            case "sending" -> new Result(true, "sending", null);
            case "sent" -> new Result(true, "sent", id);
            default -> new Result(false, status, null);
        };
    }

    public List<ScheduledText> scheduled(String owner, String peer) {
        List<ScheduledText> rows = new ArrayList<>();
        var filter = and(eq("_id.owner", owner), eq("peer", peer), in("status", "pending", "sending", "failed"));
        for (var job : jobs.find(filter).sort(Sorts.ascending("dueAt")).limit(100)) {
            String id = job.get("_id", Document.class).getString("clientId");
            rows.add(new ScheduledText(id, crypto.decrypt(job.getString("content")), job.getDate("dueAt").getTime(),
                    job.getInteger("ttlSeconds"), job.getString("status")));
        }
        return rows;
    }

    public boolean cancel(String owner, String peer, String request) {
        return jobs.updateOne(and(eq("_id", key(owner, request)), eq("peer", peer), in("status", "pending", "failed")),
                terminal("cancelled")).getMatchedCount() == 1;
    }

    private Document claim(Bson match) {
        long now = System.currentTimeMillis();
        return jobs.findOneAndUpdate(and(match, lte("availableAt", new Date(now))),
                combine(set("status", "sending"), set("lease", UUID.randomUUID().toString()),
                        set("availableAt", new Date(now + 60000)), min("firstAttempt", new Date(now))),
                new FindOneAndUpdateOptions().sort(Sorts.ascending("availableAt")).returnDocument(ReturnDocument.AFTER));
    }

    private Bson terminal(String status) {
        return combine(set("status", status), unset("content"), unset("replyTo"), unset("lease"),
                unset("availableAt"), set("purgeAt", new Date(System.currentTimeMillis() + RETENTION)));
    }

    private Result deliver(Document job) {
        Document id = job.get("_id", Document.class);
        String owner = id.getString("owner"), peer = job.getString("peer"), messageId = job.getString("messageId");
        Bson lease = and(eq("_id", id), eq("lease", job.getString("lease")));
        int lifetime = job.getInteger("ttlSeconds");
        try {
            // Enforce current permissions, even if the schedule was accepted months ago.
            Document sender = users.find(and(eq("_id", owner), ne("banned", true)))
                    .projection(new Document("retention", 1)).first();
            Date expires = DataRetention.expiry(sender, job.getDate("firstAttempt"), lifetime);
            if (sender == null) {
                throw ApiException.forbidden("sender unavailable");
            }
            chat.requireDelivery(owner, peer);
            String parent = job.getString("replyTo");
            Document quote = parent == null ? null : chat.parent(owner, peer, parent);
            boolean created = (expires == null || expires.after(new Date()))
                    && messages.insertDelivery(messageId, owner, peer, job.getString("content"), quote, expires);
            jobs.updateOne(lease, terminal("sent"));
            if (created) {
                String body = job.getString("content");
                events.notifyNewMessage(peer, owner, messageId,
                        expires == null && !ChatEnvelopeService.encrypted(body) ? crypto.decrypt(body) : null);
            }
            return result("sent", messageId);
        } catch (ApiException denied) {
            jobs.updateOne(lease, terminal("failed"));
            return result("failed", null);
        }
    }

    @Scheduled(fixedDelay = 1500)
    public void dispatch() {
        for (int i = 0; i < 50; i++) {
            Document job = claim(new Document());
            if (job == null) break;
            try {
                deliver(job);
            } catch (RuntimeException unavailable) {
                // A failed worker releases this job automatically when its lease expires.
                log.warn("Direct delivery interrupted, will retry after lease expiry");
                break;
            }
        }
    }

    @Scheduled(fixedDelay = 2000)
    public void expire() {
        for (int i = 0; i < 100; i++) {
            Document removed = messages.removeExpired();
            if (removed == null) break;
            events.notifyChange(removed.getString("from"), removed.getString("to"), removed.getString("_id"));
        }
    }
}
