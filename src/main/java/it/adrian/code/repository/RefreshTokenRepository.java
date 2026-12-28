package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Sorts;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Updates.*;

/** A refresh family has one live row. Rotation updates it in place so a
 * concurrent logout/revocation cannot be undone by issuing a descendant. */
@Repository
public class RefreshTokenRepository {
    private final MongoCollection<Document> tokens;
    private final MongoCollection<Document> push;
    private final MongoCollection<Document> challenges;
    private final MongoCollection<Document> approvals;

    public RefreshTokenRepository(MongoDatabase database) {
        this.tokens = database.getCollection(CollectionNames.REFRESH_TOKENS);
        this.push = database.getCollection("browser_push");
        this.challenges = database.getCollection(CollectionNames.PENDING_LOGINS);
        this.approvals = database.getCollection(CollectionNames.QR_CHALLENGES);
        tokens.createIndex(Indexes.ascending("expires_at"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        tokens.createIndex(Indexes.ascending("token"), new IndexOptions().unique(true));
        tokens.createIndex(Indexes.ascending("user_id", "revoked", "family_id", "expires_at"));
    }

    private static String randomToken() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    private static Bson live() {
        return and(eq("revoked", false), gt("expires_at", new Date()));
    }

    public String issue(String userId, String familyId, long ttlSeconds, String device) {
        String token = randomToken();
        long now = TimeUtil.nowSeconds();
        tokens.insertOne(new Document("token", token).append("user_id", userId)
                .append("family_id", familyId).append("revoked", false).append("device", device)
                .append("expires_at", new Date((now + ttlSeconds) * 1000))
                .append("issued_at", now).append("refreshed_at", now));
        return token;
    }

    public Optional<String> rotate(String oldToken, long ttlSeconds) {
        String next = randomToken();
        long now = TimeUtil.nowSeconds();
        Document old = tokens.findOneAndUpdate(and(eq("token", oldToken), live()),
                combine(set("token", next), set("refreshed_at", now),
                        set("expires_at", new Date((now + ttlSeconds) * 1000))));
        if (old == null) return Optional.empty();
        // Keep the consumed value only until its original TTL, for replay detection.
        old.remove("_id");
        old.put("revoked", true);
        tokens.insertOne(old);
        return Optional.of(next);
    }

    public Optional<Document> findByToken(String token) {
        return Optional.ofNullable(tokens.find(eq("token", token)).first());
    }

    public Optional<String> familyIdFor(String token, String owner) {
        return Optional.ofNullable(tokens.find(and(eq("token", token), eq("user_id", owner), live()))
                .projection(include("family_id")).first()).map(d -> d.getString("family_id"));
    }

    public boolean active(String owner, String family) {
        return family != null && !family.isBlank() && tokens.find(and(eq("user_id", owner),
                eq("family_id", family), live())).projection(include("_id")).first() != null;
    }

    public List<Document> sessions(String owner) {
        return tokens.find(and(eq("user_id", owner), live()))
                .projection(include("family_id", "device", "issued_at", "refreshed_at", "expires_at"))
                .sort(Sorts.descending("refreshed_at", "issued_at")).into(new ArrayList<>());
    }

    public boolean revokeFamily(String owner, String familyId) {
        boolean changed = tokens.updateMany(and(eq("user_id", owner), eq("family_id", familyId),
                eq("revoked", false)), set("revoked", true)).getModifiedCount() > 0;
        push.deleteMany(and(eq("owner", owner), or(eq("family_id", familyId), eq("family_id", null))));
        return changed;
    }

    public void deleteAllForUser(String userId) {
        challenges.deleteMany(eq("user_id", userId));
        approvals.deleteMany(eq("approved_user_id", userId));
        tokens.deleteMany(eq("user_id", userId));
        push.deleteMany(eq("owner", userId));
    }
}
