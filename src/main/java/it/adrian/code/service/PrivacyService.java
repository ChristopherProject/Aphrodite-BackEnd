package it.adrian.code.service;

import it.adrian.code.repository.UserRepository;
import it.adrian.code.util.PrivacyRules;
import it.adrian.code.web.exception.ApiException;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

@Service
@RequiredArgsConstructor
public class PrivacyService {

    public static final String FIELD_LAST_SEEN = "last_seen";
    public static final String FIELD_CALLS = "calls";
    public static final String FIELD_MESSAGES = "messages";

    public static final String FIELD_AVATAR = "avatar";
    public static final Set<String> KNOWN_FIELDS = Set.copyOf(PrivacyRules.FIELDS);
    private static final int MAX_EXCEPTIONS = 100;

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
        if (requesterUserId == null || !KNOWN_FIELDS.contains(field)) return false;
        if (targetUserId.equals(requesterUserId)) return true;
        return users.messageRelationship(requesterUserId, targetUserId).filter(pair -> !pair.blocked())
                .map(pair -> PrivacyRules.allows(users.getPrivacy(targetUserId), field, requesterUserId, pair.mutual())).orElse(false);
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
            case FRIENDS -> mutual.getAsBoolean();
            default -> false;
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
        for (String field : PrivacyRules.FIELDS) out.put(field, PrivacyRules.policy(p, field));
        return out;
    }

    /** Legacy clients update only the fields they submitted. */
    public void update(String owner, Map<String, String> policy) {
        Document patch = new Document();
        for (String field : PrivacyRules.FIELDS) {
            if (policy.containsKey(field)) patch.put(field, checkedAudience(policy.get(field)));
        }
        users.patchPrivacy(owner, patch);
    }

    public record Exceptions(List<String> allow, List<String> deny) {}
    public record Preferences(Map<String, String> audience, Map<String, Exceptions> exceptions, boolean relayOnly) {}
    public record Contact(String id, String username) {}
    public record Options(Preferences preferences, List<Contact> contacts, boolean turnAvailable, boolean relayRequired) {}

    public Options options(String owner, boolean available, boolean required) {
        Document privacy = users.getPrivacy(owner);
        var audience = new LinkedHashMap<String, String>();
        var exceptions = new LinkedHashMap<String, Exceptions>();
        for (String field : PrivacyRules.FIELDS) {
            audience.put(field, PrivacyRules.policy(privacy, field));
            exceptions.put(field, new Exceptions(privacy.getList("allow_" + field, String.class, List.of()),
                    privacy.getList("deny_" + field, String.class, List.of())));
        }
        var contacts = users.mutualContacts(owner).stream()
                .map(doc -> new Contact(doc.getString("_id"), doc.getString("username"))).toList();
        return new Options(new Preferences(audience, exceptions, privacy.getBoolean("relay_only", false)),
                contacts, available, required);
    }

    public void replace(String owner, Preferences settings, boolean available) {
        if (settings == null || settings.audience() == null || settings.exceptions() == null
                || !KNOWN_FIELDS.equals(settings.audience().keySet()) || !KNOWN_FIELDS.equals(settings.exceptions().keySet())) {
            throw ApiException.badRequest("expected a complete set of privacy choices");
        }
        Document old = users.getPrivacy(owner);
        if (settings.relayOnly() && !available && !old.getBoolean("relay_only", false)) {
            throw ApiException.badRequest("TURN unavailable");
        }
        var contacts = new HashSet<String>();
        users.mutualContacts(owner).forEach(doc -> contacts.add(doc.getString("_id")));
        Document patch = new Document("relay_only", settings.relayOnly());
        for (String field : PrivacyRules.FIELDS) {
            patch.put(field, checkedAudience(settings.audience().get(field)));
            Exceptions choices = settings.exceptions().get(field);
            if (choices == null || choices.allow() == null || choices.deny() == null
                    || choices.allow().size() + choices.deny().size() > MAX_EXCEPTIONS) {
                throw ApiException.badRequest("invalid privacy exceptions");
            }
            Set<String> seen = new HashSet<>();
            for (String prefix : List.of("allow_", "deny_")) {
                String key = prefix + field;
                List<String> previous = old.getList(key, String.class, List.of());
                List<String> ids = prefix.equals("allow_") ? choices.allow() : choices.deny();
                for (String id : ids) {
                    if (id == null || !seen.add(id) || !(contacts.contains(id) || previous.contains(id))) {
                        throw ApiException.badRequest("invalid contact exception");
                    }
                }
                patch.put(key, List.copyOf(ids));
            }
        }
        users.patchPrivacy(owner, patch);
    }

    private static String checkedAudience(String value) {
        if (value == null || !PrivacyRules.AUDIENCES.contains(value)) throw ApiException.badRequest("invalid audience");
        return value;
    }
}
