package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.UpdateResult;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * QR passwordless login state. The originating device creates a challenge,
 * shows the QR, and polls; an already-authenticated peer scans and approves.
 * Status transitions: {@code pending → approved} (single-write via
 * {@code findOneAndUpdate}-style guard) or auto-removed by the TTL index.
 */
@Repository
public class QrChallengeRepository {

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_APPROVED = "approved";

    private final MongoCollection<Document> challenges;

    public QrChallengeRepository(MongoDatabase database) {
        this.challenges = database.getCollection(CollectionNames.QR_CHALLENGES);
        try {
            challenges.createIndex(Indexes.ascending("expires_at"),
                    new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        } catch (Exception ignored) {}
    }

    /***
     *
     * @param ttlSeconds challenge lifetime
     * @return the new challenge document containing {@code _id} (challenge id)
     *         and {@code nonce} (random secret to be embedded in the QR).
     */
    public Document create(long ttlSeconds) {
        String challengeId = UUID.randomUUID().toString();
        String nonce = UUID.randomUUID().toString().replace("-", "");
        Date expires = new Date((TimeUtil.nowSeconds() + ttlSeconds) * 1000);
        Document doc = new Document()
                .append("_id", challengeId)
                .append("nonce", nonce)
                .append("status", STATUS_PENDING)
                .append("approved_user_id", null)
                .append("created_at", TimeUtil.nowSeconds())
                .append("expires_at", expires);
        challenges.insertOne(doc);
        return doc;
    }

    /***
     *
     * @param challengeId challenge id
     * @return the document, if still alive.
     */
    public Optional<Document> findById(String challengeId) {
        return Optional.ofNullable(challenges.find(Filters.and(Filters.eq("_id", challengeId),
                Filters.gt("expires_at", new Date()))).first());
    }

    /***
     *
     * @param challengeId challenge id to approve
     * @param nonce nonce from the QR (must match the stored one to prevent
     *              an attacker from approving by id alone)
     * @param userId user id of the approver (authenticated)
     * @param session linked device session that approved the sign-in
     * @return true if the challenge moved from pending → approved exactly once.
     */
    public boolean approve(String challengeId, String nonce, String userId, String session) {
        UpdateResult res = challenges.updateOne(
                Filters.and(
                        Filters.eq("_id", challengeId),
                        Filters.eq("nonce", nonce),
                        Filters.gt("expires_at", new Date()),
                        Filters.eq("status", STATUS_PENDING)),
                Updates.combine(
                        Updates.set("status", STATUS_APPROVED),
                        Updates.set("approved_user_id", userId),
                        Updates.set("approved_session", session),
                        Updates.set("approved_at", TimeUtil.nowSeconds())));
        return res.getModifiedCount() == 1;
    }

    /** Claim the approval before issuing a session, including concurrent polling on another node. */
    public Optional<Document> claim(String challengeId) {
        return Optional.ofNullable(challenges.findOneAndDelete(Filters.and(
                Filters.eq("_id", challengeId), Filters.eq("status", STATUS_APPROVED),
                Filters.gt("expires_at", new Date()))));
    }
}
