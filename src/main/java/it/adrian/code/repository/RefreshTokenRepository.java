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
    public static final long DEFAULT_IDLE = 7 * 86400L;
    public static final long DEFAULT_LIFETIME = 30 * 86400L;
    private final MongoCollection<Document> tokens;
    private final MongoCollection<Document> logins;
    private final MongoCollection<Document> push;
    private final MongoCollection<Document> nativePush;
    private final MongoCollection<Document> challenges;
    private final MongoCollection<Document> approvals;

    public RefreshTokenRepository(MongoDatabase database) {
        this.tokens = database.getCollection(CollectionNames.REFRESH_TOKENS);
        this.logins = database.getCollection("account_signins");
        logins.createIndex(Indexes.ascending("at"), new IndexOptions().expireAfter(30L, TimeUnit.DAYS));
        logins.createIndex(Indexes.ascending("owner", "at"));
        this.push = database.getCollection("browser_push");
        this.nativePush = database.getCollection(CollectionNames.NATIVE_PUSH);
        this.challenges = database.getCollection(CollectionNames.PENDING_LOGINS);
        this.approvals = database.getCollection(CollectionNames.QR_CHALLENGES);
        tokens.createIndex(Indexes.ascending("expires_at"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        tokens.createIndex(Indexes.ascending("token"), new IndexOptions().unique(true));
        tokens.createIndex(Indexes.ascending("user_id", "revoked", "family_id", "expires_at"));
    }

    private static String randomToken() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    /** Also used by SSE and queued push delivery. TTL cleanup is not an authorization check. */
    public static Bson live() {
        long now = TimeUtil.nowSeconds();
        return and(eq("revoked", false), gt("expires_at", new Date()),
                or(gt("idle_until", now), and(exists("idle_until", false), gt("refreshed_at", now - DEFAULT_IDLE))),
                or(gt("absolute_until", now), and(exists("absolute_until", false), gt("issued_at", now - DEFAULT_LIFETIME))));
    }

    public String issue(String userId, String familyId, long ttlSeconds, String device) {
        String token = randomToken();
        long now = TimeUtil.nowSeconds();
        tokens.insertOne(new Document("token", token).append("user_id", userId)
                .append("family_id", familyId).append("revoked", false).append("device", device)
                .append("expires_at", new Date((now + ttlSeconds) * 1000))
                .append("idle_seconds", DEFAULT_IDLE).append("idle_until", now + DEFAULT_IDLE)
                .append("absolute_until", now + DEFAULT_LIFETIME).append("active_at", now)
                .append("notified_through", new Date())
                .append("issued_at", now).append("refreshed_at", now));
        return token;
    }

    public Optional<String> rotate(String oldToken, long ttlSeconds) {
        String next = randomToken();
        long now = TimeUtil.nowSeconds();
        // Freeze the idle deadline of legacy sessions before updating their refresh time.
        var fallback = new Document("$add", List.of("$refreshed_at", DEFAULT_IDLE));
        var rotation = new Document("token", next).append("refreshed_at", now)
                .append("expires_at", new Date((now + ttlSeconds) * 1000))
                .append("idle_until", new Document("$ifNull", List.of("$idle_until", fallback)))
                .append("active_at", new Document("$ifNull", List.of("$active_at", "$refreshed_at")));
        Document old = tokens.findOneAndUpdate(and(eq("token", oldToken), live()),
                List.of(new Document("$set", rotation)));
        if (old == null) return Optional.empty();
        // Keep the consumed value only until its original TTL, for replay detection.
        tokens.insertOne(new Document("token", oldToken).append("revoked", true)
                .append("user_id", old.getString("user_id")).append("family_id", old.getString("family_id"))
                .append("expires_at", old.getDate("expires_at")));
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
                .projection(include("family_id", "device", "alias", "issued_at", "refreshed_at", "expires_at",
                        "active_at", "idle_until", "idle_seconds", "absolute_until"))
                .sort(Sorts.descending("refreshed_at", "issued_at")).into(new ArrayList<>());
    }

    private static Bson owned(String owner, String family) {
        return and(eq("user_id", owner), eq("family_id", family), live());
    }

    /** Token rotation, SSE, background reads and requests after expiry cannot renew idle time. */
    public boolean touch(String owner, String family) {
        long now = TimeUtil.nowSeconds();
        var idle = new Document("$ifNull", List.of("$idle_seconds", DEFAULT_IDLE));
        var fields = new Document("active_at", now).append("idle_until", new Document("$add", List.of(now, idle)));
        return tokens.updateOne(owned(owner, family), List.of(new Document("$set", fields))).getMatchedCount() == 1;
    }

    public boolean configure(String owner, String family, long idle, long lifetime) {
        long now = TimeUtil.nowSeconds();
        var fields = new Document("idle_seconds", idle).append("idle_until", now + idle).append("active_at", now)
                .append("absolute_until", new Document("$add", List.of("$issued_at", lifetime)));
        return tokens.updateOne(and(owned(owner, family), gt("issued_at", now - lifetime)),
                List.of(new Document("$set", fields))).getMatchedCount() == 1;
    }

    public boolean rename(String owner, String family, String alias) {
        return tokens.updateOne(owned(owner, family), alias.isBlank() ? unset("alias") : set("alias", alias))
                .getMatchedCount() == 1;
    }

    public boolean recentlySignedIn(String owner, String family) {
        return tokens.find(and(owned(owner, family), gt("issued_at", TimeUtil.nowSeconds() - 300)))
                .projection(include("_id")).first() != null;
    }

    public List<String> others(String owner, String current) {
        challenges.deleteMany(eq("user_id", owner));
        approvals.deleteMany(eq("approved_user_id", owner));
        return tokens.distinct("family_id", and(eq("user_id", owner), ne("family_id", current),
                eq("revoked", false)), String.class).into(new ArrayList<>());
    }

    public void signedIn(String owner, String family, String device) {
        logins.insertOne(new Document("_id", family).append("owner", owner)
                .append("at", new Date()).append("device", device));
    }

    public List<Document> history(String owner) {
        return logins.find(and(eq("owner", owner), gt("at", new Date(System.currentTimeMillis() - DEFAULT_LIFETIME * 1000))))
                .sort(Sorts.descending("at")).limit(30).into(new ArrayList<>());
    }

    public Date notifiedThrough(String owner, String family) {
        var row = tokens.find(owned(owner, family)).projection(include("notified_through", "issued_at")).first();
        if (row == null) return new Date();
        return row.get("notified_through", new Date(((Number) row.get("issued_at")).longValue() * 1000));
    }

    public void acknowledge(String owner, String family, long time) {
        tokens.updateOne(owned(owner, family), max("notified_through", new Date(Math.min(time, System.currentTimeMillis()))));
    }

    public void clearHistory(String owner) {
        logins.deleteMany(eq("owner", owner));
    }

    public boolean revokeFamily(String owner, String familyId) {
        boolean changed = tokens.updateMany(and(eq("user_id", owner), eq("family_id", familyId),
                eq("revoked", false)), combine(set("revoked", true), unset("alias"), unset("device"))).getModifiedCount() > 0;
        push.deleteMany(and(eq("owner", owner), or(eq("family_id", familyId), eq("family_id", null))));
        nativePush.deleteMany(and(eq("owner", owner), eq("family_id", familyId)));
        return changed;
    }

    public void deleteAllForUser(String userId) {
        challenges.deleteMany(eq("user_id", userId));
        approvals.deleteMany(eq("approved_user_id", userId));
        tokens.deleteMany(eq("user_id", userId));
        push.deleteMany(eq("owner", userId));
        nativePush.deleteMany(eq("owner", userId));
    }
}
