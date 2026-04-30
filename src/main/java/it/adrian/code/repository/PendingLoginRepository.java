package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.result.DeleteResult;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Pending second-factor challenges between password verification and the
 * actual JWT issuance. Auto-expires via TTL on {@code expires_at}.
 */
@Repository
public class PendingLoginRepository {

    private final MongoCollection<Document> pending;

    public PendingLoginRepository(MongoDatabase database) {
        this.pending = database.getCollection(CollectionNames.PENDING_LOGINS);
        try {
            pending.createIndex(Indexes.ascending("expires_at"),
                    new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        } catch (Exception ignored) {}
    }

    /***
     *
     * @param userId user that just passed the password check
     * @param hashedOtp SHA-256 of the OTP we just delivered
     * @param ttlSeconds challenge lifetime
     * @return generated challenge id.
     */
    public String create(String userId, String hashedOtp, long ttlSeconds) {
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (pending.find(Filters.eq("_id", id)).first() != null);
        Date expires = new Date((TimeUtil.nowSeconds() + ttlSeconds) * 1000);
        Document doc = new Document()
                .append("_id", id)
                .append("user_id", userId)
                .append("otp_hash", hashedOtp)
                .append("expires_at", expires);
        pending.insertOne(doc);
        return id;
    }

    /***
     *
     * @param challengeId challenge id
     * @return the pending login document, if still alive.
     */
    public Optional<Document> findById(String challengeId) {
        return Optional.ofNullable(pending.find(Filters.eq("_id", challengeId)).first());
    }

    /***
     *
     * @param challengeId challenge to consume atomically
     * @return true if removed (false if already consumed / expired).
     */
    public boolean consume(String challengeId) {
        DeleteResult res = pending.deleteOne(Filters.eq("_id", challengeId));
        return res.getDeletedCount() > 0;
    }
}
