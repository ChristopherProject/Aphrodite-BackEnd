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
import java.util.Map;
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

    /***
     *
     * @param userId unique account id
     * @return public profile fields, or empty if the user does not exist.
     */
    public Optional<Map<String, Object>> findById(String userId) {
        return users.findById(userId).map(this::projectPublic);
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

    /***
     *
     * @param userId target user id whose presence we want
     * @return is_online flag (computed against ONLINE_THRESHOLD_SECONDS) and
     *         last_seen unix timestamp; empty if the user does not exist.
     */
    public Optional<Map<String, Object>> getStatus(String userId) {
        return getStatus(userId, userId);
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
        Map<String, Object> status = new LinkedHashMap<>();
        PrivacyService privacy = privacyProvider.getIfAvailable();
        boolean allowed = privacy == null || privacy.canSee(userId, requesterUserId, PrivacyService.FIELD_LAST_SEEN);
        if (!allowed) {
            status.put("is_online", false);
            status.put("last_seen", "private");
            return Optional.of(status);
        }
        Object lastSeen = userOpt.get().get("last_seen");
        if (lastSeen == null) {
            status.put("is_online", false);
            status.put("last_seen", "never");
        } else {
            long seen = ((Number) lastSeen).longValue();
            long now = TimeUtil.nowSeconds();
            status.put("is_online", (now - seen) <= props.getOnlineThresholdSeconds());
            status.put("last_seen", seen);
        }
        return Optional.of(status);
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
