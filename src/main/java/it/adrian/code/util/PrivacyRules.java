package it.adrian.code.util;

import org.bson.Document;

import java.util.List;
import java.util.Set;

public final class PrivacyRules {
    private PrivacyRules() {}

    public static final List<String> FIELDS = List.of("last_seen", "online", "avatar", "calls", "messages",
            "read_receipts", "typing", "invites", "discovery");
    public static final Set<String> AUDIENCES = Set.of("everyone", "friends", "nobody");

    public static String policy(Document privacy, String field) {
        String audience = privacy.getString(field);
        if (audience == null && field.equals("online")) return policy(privacy, "last_seen");
        if (audience == null) return switch (field) {
            // Keep existing accounts discoverable and existing group workflows compatible.
            case "invites", "discovery" -> "everyone";
            default -> "friends";
        };
        return AUDIENCES.contains(audience) ? audience : "nobody";
    }

    /** Explicit exclusions persist when a contact is removed. Grants require a current mutual relationship. */
    public static String effective(Document privacy, String field, String peer, boolean mutual) {
        if (privacy.getList("deny_" + field, String.class, List.of()).contains(peer)) return "nobody";
        if (mutual && privacy.getList("allow_" + field, String.class, List.of()).contains(peer)) return "everyone";
        return policy(privacy, field);
    }

    public static boolean allows(Document privacy, String field, String peer, boolean mutual) {
        return switch (effective(privacy, field, peer, mutual)) {
            case "everyone" -> true;
            case "friends" -> mutual;
            default -> false;
        };
    }
}
