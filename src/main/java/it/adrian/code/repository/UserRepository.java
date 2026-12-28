package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Updates;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.PrivacyRules;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * MongoDB persistence for the {@code userData} collection: accounts, profile,
 * friends/blocked lists, last-seen and OTP scratch field.
 */
@Repository
public class UserRepository {

    private final MongoCollection<Document> users;
    private final MongoCollection<Document> retiredIds;

    public UserRepository(MongoDatabase database) {
        this.users = database.getCollection(CollectionNames.USERS);
        this.retiredIds = database.getCollection("account_erasure");
    }

    /***
     *
     * @param username account username (unique on database)
     * @return true if a user with this username already exists.
     */
    public boolean existsByUsername(String username) {
        return users.find(Filters.eq("username", username)).first() != null;
    }

    /***
     *
     * @param username account username (unique on database)
     * @return the raw user document, if present.
     */
    public Optional<Document> findByUsername(String username) {
        return Optional.ofNullable(users.find(Filters.eq("username", username)).first());
    }

    /***
     *
     * @param userId unique account id (the Mongo {@code _id} field)
     * @return the raw user document, if present.
     */
    public Optional<Document> findById(String userId) {
        return Optional.ofNullable(users.find(Filters.eq("_id", userId)).first());
    }

    public boolean existsById(String userId) {
        return users.find(Filters.eq("_id", userId)).projection(Projections.include("_id")).first() != null;
    }

    /** Only the account fields needed for author attribution in a page. */
    public List<Document> findAuthorProfiles(Set<String> ids) {
        if (ids.isEmpty()) return List.of();
        return users.find(Filters.in("_id", ids))
                .projection(Projections.include("_id", "username", "profile_pic"))
                .into(new ArrayList<>());
    }

    /** Project only the viewer's relationship with each target, with one query per page. */
    public List<Document> profilesVisibleTo(String viewer, Set<String> ids, boolean biography) {
        if (ids.isEmpty()) return List.of();
        var targets = new java.util.HashSet<>(ids);
        targets.add(viewer);
        var self = new Document("$eq", List.of("$_id", new Document("$literal", viewer)));
        var projection = new Document("username", 1).append("profile_pic", 1)
                .append("privacy.avatar", 1).append("privacy.allow_avatar", 1).append("privacy.deny_avatar", 1)
                .append("friend", includesViewer("friends", viewer)).append("blocked", includesViewer("enemies", viewer))
                .append("contacts", new Document("$cond", List.of(self, "$friends", List.of())))
                .append("blockedIds", new Document("$cond", List.of(self, "$enemies", List.of())));
        if (biography) projection.append("biography", 1);
        var rows = users.find(Filters.in("_id", targets)).projection(projection).into(new ArrayList<>());
        Document me = rows.stream().filter(r -> viewer.equals(r.getString("_id"))).findFirst().orElse(new Document());
        var friends = new java.util.HashSet<>(me.getList("contacts", String.class, List.of()));
        var blocked = new java.util.HashSet<>(me.getList("blockedIds", String.class, List.of()));
        List<Document> result = new ArrayList<>();
        for (Document row : rows) {
            String id = row.getString("_id");
            if (!ids.contains(id)) continue;
            boolean mutual = row.getBoolean("friend", false) && friends.contains(id);
            boolean visible = viewer.equals(id) || (!blocked.contains(id) && !row.getBoolean("blocked", false)
                    && PrivacyRules.allows(row.get("privacy", new Document()), "avatar", viewer, mutual));
            var item = new Document("_id", id).append("username", row.getString("username"))
                    .append("profile_pic", visible ? row.getString("profile_pic") : null);
            if (biography) item.append("biography", row.getString("biography"));
            result.add(item);
        }
        return result;
    }

    private static Document includesViewer(String field, String viewer) {
        return new Document("$in", List.of(new Document("$literal", viewer),
                new Document("$ifNull", List.of("$" + field, List.of()))));
    }

    public List<Document> mutualContacts(String viewer) {
        var ids = new java.util.HashSet<>(getFriends(viewer));
        ids.removeAll(getBlocked(viewer));
        if (ids.isEmpty()) return List.of();
        return users.find(Filters.and(Filters.in("_id", ids), Filters.eq("friends", viewer), Filters.ne("enemies", viewer)))
                .projection(Projections.include("username")).into(new ArrayList<>());
    }

    public void patchPrivacy(String owner, Document patch) {
        var fields = new Document();
        patch.forEach((key, value) -> fields.put("privacy." + key, value));
        if (!fields.isEmpty()) users.updateOne(Filters.eq("_id", owner), new Document("$set", fields));
    }

    public record MessageRelationship(boolean blocked, boolean mutual, String policy) {}

    /** One indexed read of both participants. Large contact lists stay in MongoDB. */
    public Optional<MessageRelationship> messageRelationship(String sender, String recipient) {
        var from = new Document("$literal", sender);
        var to = new Document("$literal", recipient);
        var peer = new Document("$cond", List.of(new Document("$eq", List.of("$_id", from)), to, from));
        var projection = new Document("_id", 1)
                .append("friend", new Document("$in", List.of(peer, new Document("$ifNull", List.of("$friends", List.of())))))
                .append("blocked", new Document("$in", List.of(peer, new Document("$ifNull", List.of("$enemies", List.of())))))
                .append("privacy.messages", 1).append("privacy.allow_messages", 1).append("privacy.deny_messages", 1);
        var pair = users.find(Filters.in("_id", sender, recipient)).projection(projection).into(new ArrayList<>());
        if (pair.size() != (sender.equals(recipient) ? 1 : 2)) return Optional.empty();
        boolean mutual = true;
        boolean blocked = false;
        Document privacy = new Document();
        for (Document row : pair) {
            mutual &= row.getBoolean("friend", false);
            blocked |= row.getBoolean("blocked", false);
            if (recipient.equals(row.getString("_id"))) privacy = row.get("privacy", new Document());
        }
        String policy = privacy.isEmpty() ? null : PrivacyRules.effective(privacy, "messages", sender, mutual);
        return Optional.of(new MessageRelationship(blocked, mutual, policy));
    }

    public List<Document> findPublicProfiles(Set<String> ids) {
        if (ids.isEmpty()) return List.of();
        return users.find(Filters.in("_id", ids))
                .projection(Projections.include("_id", "username", "profile_pic", "biography"))
                .into(new ArrayList<>());
    }

    /** The caller already lists each contact. Only the reverse edge is needed. */
    public List<Document> findContactStatuses(String callerId, Set<String> contacts) {
        if (contacts.isEmpty()) return List.of();
        var friends = new Document("$ifNull", List.of("$friends", List.of()));
        var mutual = new Document("$in", List.of(new Document("$literal", callerId), friends));
        return users.find(Filters.in("_id", contacts))
                .projection(new Document("_id", 1).append("last_seen", 1)
                        .append("mutual", mutual).append("blocked", includesViewer("enemies", callerId))
                        .append("privacy.last_seen", 1).append("privacy.allow_last_seen", 1).append("privacy.deny_last_seen", 1)
                        .append("privacy.online", 1).append("privacy.allow_online", 1).append("privacy.deny_online", 1))
                .into(new ArrayList<>());
    }

    /***
     *
     * @param username account username (unique on database)
     * @param number normalized phone number (country code + national number)
     * @param hashedPassword SHA-256 hash of the plaintext password
     * @return the generated unique user id stored as the document {@code _id}.
     */
    public String createUser(String username, String number, String hashedPassword) {
        return createUser(username, number, hashedPassword, null);
    }

    public String createUser(String username, String number, String hashedPassword, Document receipt) {
        String userId;
        do {
            userId = IdGenerator.generateRandomId();
        } while (users.find(Filters.eq("_id", userId)).first() != null
                || retiredIds.find(Filters.eq("_id", userId)).first() != null);
        Document doc = new Document()
                .append("_id", userId)
                .append("username", username)
                .append("number", number)
                .append("hash_password", hashedPassword)
                .append("role", "user");
        if (receipt != null) doc.append("beta_agreement",receipt);
        users.insertOne(doc);
        return userId;
    }

    public void initialInterests(String id, List<String> topics) {
        users.updateOne(Filters.eq("_id",id), Updates.set("garden_interests", topics));
    }

    /***
     *
     * @param username account username (unique on database).
     * Backfills the {@code role} field on legacy accounts created before the
     * role column existed; defaults to {@code "user"}.
     */
    public void ensureRole(String username) {
        Document user = users.find(Filters.eq("username", username)).first();
        if (user != null && !user.containsKey("role")) {
            users.updateOne(Filters.eq("username", username), new Document("$set", new Document("role", "user")));
        }
    }

    /***
     *
     * @param username account username (unique on database)
     * @param hashedPassword the new SHA-256 password hash to persist
     */
    public void updatePassword(String username, String hashedPassword) {
        users.updateOne(Filters.eq("username", username), Updates.combine(Updates.set("hash_password", hashedPassword),
                Updates.unset("otp_code"), Updates.unset("otp_expires_at")));
    }

    /***
     *
     * @param userId unique account id
     * @param biography new profile biography text
     */
    public void updateBiography(String userId, String biography) {
        users.updateOne(Filters.eq("_id", userId), Updates.set("biography", biography));
    }

    /***
     *
     * @param userId unique account id
     * @param url public URL of the uploaded profile picture
     */
    public void updateProfilePhoto(String userId, String url) {
        users.updateOne(Filters.eq("_id", userId), Updates.set("profile_pic", url));
    }

    /***
     *
     * @param username account username (unique on database)
     * @param epochSeconds the wall-clock unix timestamp to record as last activity
     */
    public void touchLastSeen(String username, long epochSeconds) {
        users.updateOne(Filters.eq("username", username), Updates.set("last_seen", epochSeconds));
    }

    /***
     *
     * @param userId target account id
     * @param banned true to ban (block login), false to unban
     */
    public void setBanned(String userId, boolean banned) {
        users.updateOne(Filters.eq("_id", userId), Updates.set("banned", banned));
    }

    /***
     *
     * @return all user documents (used by the admin panel listing).
     */
    public java.util.List<Document> findAll() {
        java.util.List<Document> out = new java.util.ArrayList<>();
        for (Document d : users.find()) out.add(d);
        return out;
    }

    /***
     *
     * @param userId target account id
     * @return list of restriction tokens applied to the user (never null).
     */
    public List<String> getRestrictions(String userId) {
        Document doc = users.find(Filters.eq("_id", userId)).projection(Projections.include("restrictions")).first();
        if (doc == null) return new ArrayList<>();
        List<String> r = doc.getList("restrictions", String.class);
        return r == null ? new ArrayList<>() : r;
    }

    /***
     *
     * @param userId target account id
     * @param restrictions full list of restriction tokens (replaces previous)
     */
    public void setRestrictions(String userId, List<String> restrictions) {
        users.updateOne(Filters.eq("_id", userId), Updates.set("restrictions", restrictions));
    }

    /***
     *
     * @param userId target account id
     * @return privacy map ({field -> "everyone"|"friends"|"nobody"}). Empty
     *         when the user has not configured privacy yet — callers should
     *         apply the default policy.
     */
    public Document getPrivacy(String userId) {
        Document doc = users.find(Filters.eq("_id", userId)).projection(Projections.include("privacy")).first();
        if (doc == null) return new Document();
        Document p = doc.get("privacy", Document.class);
        return p == null ? new Document() : p;
    }

    /***
     *
     * @param userId target account id
     * @param privacy privacy map (full replacement)
     */
    public void setPrivacy(String userId, Document privacy) {
        users.updateOne(Filters.eq("_id", userId), Updates.set("privacy", privacy));
    }

    /***
     *
     * @param userId target account id
     * @return 2FA settings document ({@code enabled: bool, channel: string});
     *         empty when never configured.
     */
    public Document getTwoFactor(String userId) {
        Document doc = users.find(Filters.eq("_id", userId)).first();
        if (doc == null) return new Document();
        Document tfa = doc.get("two_factor", Document.class);
        return tfa == null ? new Document() : tfa;
    }

    /***
     *
     * @param userId target account id
     * @param enabled true to enable 2FA on login
     * @param channel preferred OTP channel ("email" or "sms")
     */
    public void setTwoFactor(String userId, boolean enabled, String channel) {
        Document tfa = new Document("enabled", enabled).append("channel", channel);
        if (!changeFactor(userId, tfa)) throw it.adrian.code.web.exception.ApiException.badRequest("refresh settings");
    }

    /** Avoid overwriting a policy set by another session while the challenge was open. */
    public boolean changeFactor(String userId, Document tfa) {
        var filter = Filters.and(Filters.eq("_id", userId), Filters.exists("deleting", false),
                tfa.getBoolean("enabled") ? Filters.ne("two_factor.enabled", true)
                        : Filters.and(Filters.eq("two_factor.enabled", true), Filters.eq("two_factor.channel", tfa.getString("channel"))));
        return users.updateOne(filter, Updates.set("two_factor", tfa)).getModifiedCount() == 1;
    }

    public boolean spendTotp(String userId, String sealed, long counter) {
        return users.updateOne(Filters.and(Filters.eq("_id", userId), Filters.exists("deleting", false),
                Filters.eq("two_factor.enabled", true), Filters.eq("two_factor.channel", "totp"),
                Filters.eq("two_factor.seed", sealed), Filters.lt("two_factor.last", counter)),
                Updates.set("two_factor.last", counter)).getModifiedCount() == 1;
    }

    public boolean replaceRecoveryCodes(String owner, Document expected, List<String> hashes) {
        return users.updateOne(Filters.and(Filters.eq("_id", owner), Filters.exists("deleting", false),
                Filters.eq("two_factor", expected), Filters.eq("two_factor.enabled", true)),
                Updates.set("two_factor.recovery", hashes)).getModifiedCount() == 1;
    }

    public boolean consumeRecoveryCode(String owner, String channel, String hash) {
        return users.updateOne(Filters.and(Filters.eq("_id", owner), Filters.exists("deleting", false),
                Filters.eq("two_factor.enabled", true), Filters.eq("two_factor.channel", channel),
                Filters.eq("two_factor.recovery", hash)),
                Updates.pull("two_factor.recovery", hash)).getModifiedCount() == 1;
    }

    /***
     *
     * @param userId target account id
     * @param email recovery email used for OTP delivery (2FA, password reset)
     */
    public void setRecoveryEmail(String userId, String email) {
        users.updateOne(Filters.eq("_id", userId), Updates.set("recovery_email", email));
    }

    /***
     *
     * @param userId account that received the reset code
     * @param hashedOtp bcrypt hash of the one-time code
     */
    public void saveOtp(String userId, String hashedOtp, java.util.Date expiry) {
        users.updateOne(Filters.eq("_id", userId), Updates.combine(
                Updates.set("otp_code", hashedOtp), Updates.set("otp_expires_at", expiry)));
    }

    public boolean resetPassword(String id, String expectedOtp, String passwordHash) {
        return users.updateOne(Filters.and(Filters.eq("_id", id), Filters.eq("otp_code", expectedOtp),
                        Filters.gt("otp_expires_at", new java.util.Date()), Filters.exists("deleting", false)),
                Updates.combine(Updates.set("hash_password", passwordHash),
                        Updates.unset("otp_code"), Updates.unset("otp_expires_at"))).getModifiedCount() == 1;
    }

    public void verifyContact(String id, String channel) {
        users.updateOne(Filters.eq("_id", id), Updates.set("verified_" + channel, true));
    }

    /***
     *
     * @param userId unique account id
     * @return list of friend user ids (never null; empty if the user has none).
     */
    public List<String> getFriends(String userId) {
        Document doc = users.find(Filters.eq("_id", userId)).projection(Projections.include("friends")).first();
        if (doc == null) return new ArrayList<>();
        List<String> friends = doc.getList("friends", String.class);
        return friends == null ? new ArrayList<>() : friends;
    }

    /***
     *
     * @param userId unique account id
     * @return list of enemy (blocked) user ids (never null; empty if none).
     *         Reads the {@code enemies} field; legacy {@code blocked} docs are
     *         migrated on startup by {@code EnemiesFieldMigration}.
     */
    public List<String> getBlocked(String userId) {
        Document doc = users.find(Filters.eq("_id", userId)).projection(Projections.include("enemies")).first();
        if (doc == null) return new ArrayList<>();
        List<String> enemies = doc.getList("enemies", String.class);
        return enemies == null ? new ArrayList<>() : enemies;
    }

    /***
     *
     * @param userId the user adding a friend
     * @param friendId the user to add to the friends list
     * @return true if added; false if already present.
     */
    public boolean addFriend(String userId, String friendId) {
        return users.updateOne(Filters.and(Filters.eq("_id", userId), Filters.ne("enemies", friendId)),
                Updates.combine(Updates.addToSet("friends", friendId), Updates.pull("contact_requests", friendId)))
                .getModifiedCount() == 1;
    }

    /** A request never adds a contact on behalf of its recipient. */
    public boolean requestContact(String from, String to) {
        return users.updateOne(Filters.and(Filters.eq("_id", to), Filters.ne("friends", from),
                        Filters.ne("enemies", from)),
                Updates.addToSet("contact_requests", from)).getModifiedCount() > 0;
    }

    public boolean dismissContact(String recipient, String requester) {
        return users.updateOne(Filters.eq("_id", recipient), Updates.pull("contact_requests", requester))
                .getModifiedCount() > 0;
    }

    public int contactRequestCount(String recipient) {
        Document pending = new Document("$ifNull", List.of("$contact_requests", List.of()));
        Document row = users.find(Filters.eq("_id", recipient))
                .projection(new Document("count", new Document("$size", pending))).first();
        return row == null ? 0 : row.getInteger("count");
    }

    public List<Document> contactRequests(String recipient) {
        Document account = users.find(Filters.eq("_id", recipient))
                .projection(Projections.include("contact_requests")).first();
        if (account == null) return List.of();
        List<String> ids = account.getList("contact_requests", String.class, List.of());
        if (ids.isEmpty()) return List.of();
        return users.find(Filters.and(Filters.in("_id", ids), Filters.eq("friends", recipient),
                        Filters.ne("enemies", recipient)))
                .projection(Projections.include("_id", "username", "profile_pic", "privacy.avatar", "privacy.deny_avatar"))
                .limit(50).map(row -> {
                    if (!PrivacyRules.allows(row.get("privacy", new Document()), "avatar", recipient, false)) row.remove("profile_pic");
                    row.remove("privacy");
                    return row;
                }).into(new ArrayList<>());
    }

    /***
     *
     * @param userId the user removing a friend
     * @param friendId the user to remove from the friends list
     */
    public boolean removeFriend(String userId, String friendId) {
        users.updateOne(Filters.eq("_id", userId), Updates.pull("friends", friendId));
        return dismissContact(friendId, userId);
    }

    /***
     *
     * @param userId the user blocking someone
     * @param blockedId the user to mark as enemy (also removed from friends)
     */
    public boolean addBlocked(String userId, String blockedId) {
        users.updateOne(Filters.eq("_id", userId), Updates.combine(
                Updates.addToSet("enemies", blockedId), Updates.pull("friends", blockedId),
                Updates.pull("contact_requests", blockedId)));
        return dismissContact(blockedId, userId);
    }

    /***
     *
     * @param userId the user unblocking someone
     * @param blockedId the user to remove from the enemies list
     */
    public void removeBlocked(String userId, String blockedId) {
        users.updateOne(Filters.eq("_id", userId), Updates.pull("enemies", blockedId));
    }
}
