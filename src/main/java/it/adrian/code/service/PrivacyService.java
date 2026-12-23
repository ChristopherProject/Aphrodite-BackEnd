package it.adrian.code.service;

import it.adrian.code.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Privacy gates: each user can decide who is allowed to see their last-seen,
 * call them, or message them. Values are one of {@code everyone}, {@code
 * friends} (mutual), or {@code nobody}. Default is {@code friends} for
 * everything to err on the safer side.
 */
@Service
@RequiredArgsConstructor
public class PrivacyService {

    public static final String FIELD_LAST_SEEN = "last_seen";
    public static final String FIELD_CALLS = "calls";
    public static final String FIELD_MESSAGES = "messages";

    public static final Set<String> KNOWN_FIELDS = Set.of(FIELD_LAST_SEEN, FIELD_CALLS, FIELD_MESSAGES);

    public static final String EVERYONE = "everyone";
    public static final String FRIENDS = "friends";
    public static final String NOBODY = "nobody";

    private final UserRepository users;
    private final SocialService social;

    /***
     *
     * @param targetUserId user whose data is being requested
     * @param requesterUserId user asking to see the data
     * @param field privacy field token (last_seen / calls / messages)
     * @return true when the requester is allowed to access the field.
     */
    public boolean canSee(String targetUserId, String requesterUserId, String field) {
        if (targetUserId.equals(requesterUserId)) return true;
        Document privacy = users.getPrivacy(targetUserId);
        return allows(privacy.getString(field), () -> social.areFriends(targetUserId, requesterUserId));
    }

    boolean canMessage(String sender, String recipient, boolean forwarding) {
        return users.messageRelationship(sender, recipient)
                .filter(pair -> !pair.blocked() && (!forwarding || pair.mutual()))
                .map(pair -> sender.equals(recipient) || allows(pair.policy(), pair::mutual))
                .orElse(false);
    }

    static boolean allows(String policy, BooleanSupplier mutual) {
        return switch (policy == null ? FRIENDS : policy) {
            case EVERYONE -> true;
            case NOBODY -> false;
            default -> mutual.getAsBoolean();
        };
    }

    /***
     *
     * @param userId account whose privacy settings to read
     * @return current privacy values, defaulted where missing.
     */
    public Map<String, String> currentPolicy(String userId) {
        Document p = users.getPrivacy(userId);
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : KNOWN_FIELDS) out.put(f, p.getString(f) != null ? p.getString(f) : FRIENDS);
        return out;
    }

    /***
     *
     * @param userId account being updated
     * @param policy map of field -> value (EVERYONE / FRIENDS / NOBODY).
     *               Unknown fields are dropped.
     */
    public void update(String userId, Map<String, String> policy) {
        Document doc = new Document();
        for (Map.Entry<String, String> e : policy.entrySet()) {
            if (!KNOWN_FIELDS.contains(e.getKey())) continue;
            String value = e.getValue();
            if (!EVERYONE.equals(value) && !FRIENDS.equals(value) && !NOBODY.equals(value)) continue;
            doc.put(e.getKey(), value);
        }
        users.setPrivacy(userId, doc);
    }
}
