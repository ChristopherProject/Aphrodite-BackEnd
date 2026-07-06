package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.DeleteResult;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * MongoDB persistence for {@code refresh_tokens}. Each row pairs a random
 * opaque token with a {@code user_id} and a {@code family_id}: the family
 * lets us detect reuse of a revoked token and revoke every descendant in one
 * shot (OWASP refresh-token rotation pattern). TTL on {@code expires_at}
 * cleans expired rows automatically.
 */
@Repository
public class RefreshTokenRepository {

    private final MongoCollection<Document> tokens;

    public RefreshTokenRepository(MongoDatabase database) {
        this.tokens = database.getCollection(CollectionNames.REFRESH_TOKENS);
        try {
            tokens.createIndex(Indexes.ascending("expires_at"),
                    new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
            tokens.createIndex(Indexes.ascending("token"), new IndexOptions().unique(true));
        } catch (Exception ignored) {}
    }

    /***
     *
     * @param userId owner of the token
     * @param familyId rotation family — preserved across rotations, regenerated on login
     * @param ttlSeconds lifetime in seconds (used for the TTL index)
     * @return the freshly minted opaque refresh token (random UUID).
     */
    public String issue(String userId, String familyId, long ttlSeconds) {
        String token = UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "");
        Date expires = new Date((TimeUtil.nowSeconds() + ttlSeconds) * 1000);
        Document doc = new Document()
                .append("token", token)
                .append("user_id", userId)
                .append("family_id", familyId)
                .append("revoked", false)
                .append("expires_at", expires)
                .append("issued_at", TimeUtil.nowSeconds());
        tokens.insertOne(doc);
        return token;
    }

    /***
     *
     * @param token opaque token presented by the caller
     * @return the document if present (regardless of revocation status).
     */
    public Optional<Document> findByToken(String token) {
        return Optional.ofNullable(tokens.find(Filters.eq("token", token)).first());
    }

    /***
     * @param token opaque refresh token
     * @return rotation family id when the token exists.
     */
    public Optional<String> familyIdFor(String token) {
        return findByToken(token).map(d -> d.getString("family_id"));
    }

    /***
     *
     * @param token opaque token to mark as consumed
     */
    public void revoke(String token) {
        tokens.updateOne(Filters.eq("token", token), Updates.set("revoked", true));
    }

    /***
     *
     * @param familyId family id to nuke (called on detected reuse of a revoked
     *                 child token — disconnects every device in this lineage)
     */
    public void revokeFamily(String familyId) {
        tokens.updateMany(Filters.eq("family_id", familyId), Updates.set("revoked", true));
    }

    /***
     *
     * @param userId target user
     * @return number of refresh tokens deleted (used on logout-all-sessions).
     */
    public long deleteAllForUser(String userId) {
        DeleteResult res = tokens.deleteMany(Filters.eq("user_id", userId));
        return res.getDeletedCount();
    }
}
