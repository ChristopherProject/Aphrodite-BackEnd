package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.util.PhoneFormatter;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Account-centric read/write operations: profile lookup, password change,
 * online presence.
 */
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository users;
    private final PasswordService passwords;
    private final AphroditeProperties props;
    private final org.springframework.beans.factory.ObjectProvider<PrivacyService> privacyProvider;

    /***
     *
     * @param username account username
     * @return public profile fields plus phone_number, or empty if missing.
     */
    public Optional<Map<String, Object>> findByUsername(String username) {
        return users.findByUsername(username).map(this::projectFull);
    }

    public Optional<Map<String, Object>> findPublicByUsername(String username) {
        return users.findByUsername(username).map(this::projectPublic);
    }

    /***
     *
     * @param userId unique account id
     * @return public profile fields, or empty if the user does not exist.
     */
    public Optional<Map<String, Object>> findById(String userId) {
        return users.findById(userId).map(this::projectPublic);
    }

    /** Preserve contact list order independently of Mongo's result order. */
    List<Map<String, Object>> publicProfiles(List<String> ids) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Document user : users.findPublicProfiles(new LinkedHashSet<>(ids))) {
            byId.put(user.getString("_id"), projectPublic(user));
        }
        return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    public record AuthorProfile(String username, String profilePic) {}

    public Map<String, AuthorProfile> authorProfiles(Set<String> ids) {
        Map<String, AuthorProfile> profiles = new LinkedHashMap<>();
        for (Document user : users.findAuthorProfiles(ids)) {
            profiles.put(user.getString("_id"),
                    new AuthorProfile(user.getString("username"), user.getString("profile_pic")));
        }
        return profiles;
    }

    /***
     *
     * @param username caller's username extracted from the JWT
     * @return private "me" payload (user_id + phone_number).
     */
    public Map<String, Object> me(String username) {
        Document doc = users.findByUsername(username)
                .orElseThrow(() -> ApiException.unauthorized("invalid token or expired"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user_id", doc.getString("_id"));
        out.put("phone_number", PhoneFormatter.format(doc.getString("number")));
        return out;
    }

    /***
     *
     * @param username caller's username
     * @param currentPassword plaintext current password (must match stored hash)
     * @param newPassword plaintext new password (length validated by the DTO)
     * @return true if the password was rotated.
     */
    public boolean changePassword(String username, String currentPassword, String newPassword) {
        Optional<Document> userOpt = users.findByUsername(username);
        if (userOpt.isEmpty()) return false;
        if (!passwords.verify(currentPassword, userOpt.get().getString("hash_password"))) return false;
        users.updatePassword(username, passwords.hash(newPassword));
        return true;
    }

    public Map<String, Map<String, Object>> contactStatuses(String requesterId) {
        var ids = new LinkedHashSet<>(users.getFriends(requesterId));
        if (ids.isEmpty()) return Map.of();
        long now = TimeUtil.nowSeconds();
        Map<String, Map<String, Object>> statuses = new LinkedHashMap<>();
        for (Document row : users.findContactStatuses(requesterId, ids)) {
            String id = row.getString("_id");
            boolean allowed = requesterId.equals(id) || PrivacyService.allows(
                    row.getString("policy"), () -> row.getBoolean("mutual", false));
            statuses.put(id, status(row, allowed, now));
        }
        return statuses;
    }

    /***
     *
     * @param userId target user id whose presence to fetch
     * @param requesterUserId caller's user id (for the privacy gate)
     * @return is_online + last_seen, masked to "private" when the requester is
     *         not allowed by the target's privacy settings.
     */
    public Optional<Map<String, Object>> getStatus(String userId, String requesterUserId) {
        Optional<Document> userOpt = users.findById(userId);
        if (userOpt.isEmpty()) return Optional.empty();
        PrivacyService privacy = privacyProvider.getIfAvailable();
        boolean allowed = privacy == null || privacy.canSee(userId, requesterUserId, PrivacyService.FIELD_LAST_SEEN);
        return Optional.of(status(userOpt.get(), allowed, TimeUtil.nowSeconds()));
    }

    private Map<String, Object> status(Document user, boolean allowed, long now) {
        if (!allowed) return Map.of("is_online", false, "last_seen", "private");
        if (!(user.get("last_seen") instanceof Number seen)) return Map.of("is_online", false, "last_seen", "never");
        return Map.of("is_online", now - seen.longValue() <= props.getOnlineThresholdSeconds(),
                "last_seen", seen.longValue());
    }

    private Map<String, Object> projectPublic(Document doc) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user_id", doc.getString("_id"));
        out.put("username", doc.getString("username"));
        out.put("biography", doc.getString("biography"));
        out.put("profile_pic", doc.getString("profile_pic"));
        return out;
    }

    private Map<String, Object> projectFull(Document doc) {
        Map<String, Object> out = projectPublic(doc);
        out.put("phone_number", PhoneFormatter.format(doc.getString("number")));
        return out;
    }
}
