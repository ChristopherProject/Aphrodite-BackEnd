package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin operations: user listing + ban/unban + per-action restrictions +
 * "ghost mode" inspection of accounts and conversations for trust &amp; safety
 * purposes. Every entry point asserts the caller's role is {@code admin}.
 * Ghost-mode inspections emit an audit log line for traceability.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminService {

    public static final String ROLE_ADMIN = "admin";

    private final UserRepository users;
    private final ChatService chat;
    private final SocialService social;

    // Reviewing the specific item a user reported is independent of unrestricted inspection.
    @org.springframework.beans.factory.annotation.Value("${APHRODITE_ADMIN_INSPECTION:false}")
    private boolean inspectionEnabled;

    public boolean inspectionEnabled() { return inspectionEnabled; }

    private void requireInspection(AuthenticatedUser caller) {
        requireAdmin(caller);
        if (!inspectionEnabled) throw ApiException.forbidden("inspection disabled");
    }

    /***
     *
     * @param caller authenticated caller (must hold the admin role)
     * @throws ApiException 401 when the caller is not an administrator.
     */
    public void requireAdmin(AuthenticatedUser caller) {
        if (caller == null || !ROLE_ADMIN.equalsIgnoreCase(caller.role())) {
            throw ApiException.unauthorized("admin role required");
        }
    }

    /***
     *
     * @param caller authenticated administrator
     * @return summary view of every account (id, username, role, banned).
     */
    public List<Map<String, Object>> listUsers(AuthenticatedUser caller) {
        requireAdmin(caller);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : users.findAll()) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("user_id", d.getString("_id"));
            view.put("username", d.getString("username"));
            view.put("role", d.getString("role"));
            view.put("banned", Boolean.TRUE.equals(d.getBoolean("banned")));
            if (inspectionEnabled) view.put("last_seen", d.get("last_seen"));
            out.add(view);
        }
        return out;
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target account id to ban (login is blocked while banned)
     */
    public void ban(AuthenticatedUser caller, String userId) {
        requireAdmin(caller);
        if (caller.userId().equals(userId)) {
            throw ApiException.badRequest("cannot ban yourself");
        }
        users.setBanned(userId, true);
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target account id to unban
     */
    public void unban(AuthenticatedUser caller, String userId) {
        requireAdmin(caller);
        users.setBanned(userId, false);
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target account id
     * @param restrictions full list of restriction tokens to apply (replaces
     *                     any previous list)
     */
    public void setRestrictions(AuthenticatedUser caller, String userId, List<String> restrictions) {
        requireAdmin(caller);
        for (String r : restrictions) {
            if (!RestrictionService.KNOWN.contains(r)) {
                throw ApiException.badRequest("unknown restriction: " + r);
            }
        }
        users.setRestrictions(userId, restrictions);
    }

    /***
     *
     * @param caller authenticated administrator (must be admin)
     * @param userId target account id whose 360° view is requested
     * @return profile, friends, enemies and current restrictions for the user.
     *         Emits an audit log line: every ghost-mode access is recorded.
     */
    public Map<String, Object> ghostInspect(AuthenticatedUser caller, String userId) {
        requireInspection(caller);
        Document user = users.findById(userId).orElseThrow(() -> ApiException.notFound("user not found"));
        log.warn("AUDIT ghost-inspect admin={} target_user={}", caller.username(), userId);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("user_id", user.getString("_id"));
        view.put("username", user.getString("username"));
        view.put("biography", user.getString("biography"));
        view.put("profile_pic", user.getString("profile_pic"));
        view.put("role", user.getString("role"));
        view.put("banned", Boolean.TRUE.equals(user.getBoolean("banned")));
        view.put("restrictions", users.getRestrictions(userId));
        view.put("friends", social.friendsOf(userId));
        view.put("enemies", social.blockedOf(userId));
        view.put("last_seen", user.get("last_seen"));
        return view;
    }

    /***
     *
     * @param caller authenticated administrator (must be admin)
     * @param userId one side of the conversation
     * @param peerId the other side
     * @return the full message history between the two users. Emits an audit
     *         log line for traceability of moderation actions.
     */
    public List<JsonNode> ghostConversation(AuthenticatedUser caller, String userId, String peerId) {
        requireInspection(caller);
        log.warn("AUDIT ghost-conversation admin={} userA={} userB={}", caller.username(), userId, peerId);
        return chat.conversation(userId, peerId);
    }
}
