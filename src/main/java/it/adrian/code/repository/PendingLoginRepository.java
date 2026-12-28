package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;

@Repository
public class PendingLoginRepository {
    private final MongoCollection<Document> pending;

    public PendingLoginRepository(MongoDatabase database) {
        pending = database.getCollection(CollectionNames.PENDING_LOGINS);
        pending.createIndex(Indexes.ascending("expires_at"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        pending.createIndex(Indexes.ascending("user_id"));
    }

    /** Settings challenges belong to a specific session and cannot sign a user in. */
    public String create(String owner, String hash, long ttl, String channel, String sessionId, boolean enabled) {
        String id = UUID.randomUUID().toString();
        pending.insertOne(new Document("_id", id).append("user_id", owner).append("channel", channel)
                .append("otp_hash", hash).append("expires_at", Date.from(Instant.now().plusSeconds(ttl)))
                .append("purpose", sessionId == null ? "login" : "configure")
                .append("session_id", sessionId).append("enabled", enabled));
        return id;
    }

    public Optional<Document> findById(String id) {
        return Optional.ofNullable(pending.find(and(eq("_id", id), gt("expires_at", new Date()))).first());
    }

    public boolean consume(String id) {
        return pending.deleteOne(and(eq("_id", id), gt("expires_at", new Date()))).getDeletedCount() == 1;
    }

    public void invalidate(String owner) {
        pending.deleteMany(eq("user_id", owner));
    }
}
