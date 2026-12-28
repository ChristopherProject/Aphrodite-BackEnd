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

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * MongoDB persistence for the {@code pending_registrations} collection — the
 * temporary state of an email-OTP-gated signup. Documents auto-expire via a
 * TTL index on {@code expires_at}.
 */
@Repository
public class PendingRegistrationRepository {

    private final MongoCollection<Document> pending;

    public PendingRegistrationRepository(MongoDatabase database) {
        this.pending = database.getCollection(CollectionNames.PENDING_REGISTRATIONS);
        try {
            pending.createIndex(Indexes.ascending("expires_at"),
                    new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        } catch (Exception ignored) {
            // index may already exist with a different definition — fine
        }
    }

    /***
     *
     * @param username desired account username
     * @param hashedPassword SHA-256 of the chosen password
     * @param number normalized phone number (country + national)
     * @param email recipient email for the OTP
     * @param hashedOtp SHA-256 of the freshly generated OTP code
     * @param ttlSeconds challenge lifetime
     * @return the generated challenge id (return as a token to the caller).
     */
    public String create(String username, String hashedPassword, String number,
                         String email, String hashedOtp, long ttlSeconds) {
        return create(username,hashedPassword,number,email,hashedOtp,ttlSeconds,null);
    }

    public String create(String username, String hashedPassword, String number, String email,
                         String hashedOtp, long ttlSeconds, Document receipt) {
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (pending.find(Filters.eq("_id", id)).first() != null);
        long expires = TimeUtil.nowSeconds() + ttlSeconds;
        Document doc = new Document()
                .append("_id", id)
                .append("username", username)
                .append("hash_password", hashedPassword)
                .append("number", number)
                .append("email", email)
                .append("otp_hash", hashedOtp)
                .append("expires_at", new java.util.Date(expires * 1000));
        if (receipt != null) doc.append("beta_agreement",receipt);
        pending.insertOne(doc);
        return id;
    }

    public void invitation(String challengeId, String digest) {
        pending.updateOne(Filters.eq("_id", challengeId), com.mongodb.client.model.Updates.set("garden_ticket", digest));
    }

    public void preferences(String challengeId, java.util.List<String> values) {
        pending.updateOne(Filters.eq("_id", challengeId), com.mongodb.client.model.Updates.set("garden_interests", values));
    }

    /***
     *
     * @param challengeId the id returned by {@link #create}
     * @return the pending registration document, if still alive.
     */
    public Optional<Document> findById(String challengeId) {
        return Optional.ofNullable(pending.find(Filters.eq("_id", challengeId)).first());
    }

    /***
     *
     * @param challengeId challenge to consume
     * @return true if a row was deleted (atomic finalisation guard).
     */
    public boolean consume(String challengeId) {
        DeleteResult res = pending.deleteOne(Filters.eq("_id", challengeId));
        return res.getDeletedCount() > 0;
    }
}
