package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.concurrent.TimeUnit;

/**
 * Single-use guard for secret-chat WS envelopes. Prevents captured frames from
 * being replayed through the relay even when the HMAC is valid.
 */
@Repository
public class WsSecretReplayRepository {

    private static final long TTL_SECONDS = 86_400L;

    private final MongoCollection<Document> seen;

    public WsSecretReplayRepository(MongoDatabase database) {
        this.seen = database.getCollection(CollectionNames.WS_SECRET_DEDUP);
        try {
            seen.createIndex(Indexes.ascending("expires_at"),
                    new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        } catch (Exception ignored) {}
    }

    /***
     * @param senderId  authenticated sender
     * @param messageId client-generated payload id
     * @return true when this id is fresh; false on replay.
     */
    public boolean tryConsume(String senderId, String messageId) {
        if (senderId == null || senderId.isBlank() || messageId == null || messageId.isBlank()) {
            return false;
        }
        String id = senderId + ":" + messageId;
        if (seen.find(Filters.eq("_id", id)).first() != null) return false;
        Date expires = new Date((TimeUtil.nowSeconds() + TTL_SECONDS) * 1000);
        try {
            seen.insertOne(new Document()
                    .append("_id", id)
                    .append("expires_at", expires)
                    .append("created_at", TimeUtil.nowSeconds()));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
