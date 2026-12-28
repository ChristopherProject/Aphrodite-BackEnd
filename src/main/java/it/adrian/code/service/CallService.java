package it.adrian.code.service;

import it.adrian.code.repository.CallRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Call lifecycle and SSE notifications for terminal state changes.
 */
@Service
@RequiredArgsConstructor
public class CallService {

    private final CallRepository calls;
    private final UserRepository users;
    private final SocialService social;
    private final RestrictionService restrictions;
    private final org.springframework.beans.factory.ObjectProvider<PrivacyService> privacyProvider;
    private final RealtimeNotifier notifier;

    /***
     *
     * @param callerId caller user id
     * @param calleeId callee user id
     * @return the new call id; empty if either party is busy, blocked or not
     *         friends.
     */
    public Optional<String> initiate(String callerId, String calleeId) {
        return initiate(callerId, calleeId, "audio");
    }

    public Optional<String> initiate(String callerId, String calleeId, String mode) {
        if (!"audio".equals(mode) && !"video".equals(mode)) {
            throw ApiException.badRequest("unsupported call mode");
        }
        restrictions.assertAllowed(callerId, RestrictionService.RESTRICT_CALL);
        if (users.findById(calleeId).isEmpty()) return Optional.empty();
        if (social.eitherBlocked(callerId, calleeId)) return Optional.empty();
        PrivacyService privacy = privacyProvider.getIfAvailable();
        boolean allowed = privacy == null
                ? social.areFriends(callerId, calleeId)
                : privacy.canSee(calleeId, callerId, PrivacyService.FIELD_CALLS);
        if (!allowed) return Optional.empty();
        var created = calls.tryCreate(callerId, calleeId, mode);
        created.ifPresent(id -> notifier.ringing(calleeId, callerId, id));
        return created;
    }

    /** Disclose the effective policy only after the caller has a live call with this participant. */
    public boolean relayOnly(String id, String participant) {
        var call = calls.findById(id).orElseThrow(() -> ApiException.notFound("unknown call"));
        if (!participant.equals(call.getString("from")) && !participant.equals(call.getString("to"))) {
            throw ApiException.notFound("unknown call");
        }
        return users.getPrivacy(call.getString("from")).getBoolean("relay_only", false)
                || users.getPrivacy(call.getString("to")).getBoolean("relay_only", false);
    }

    public int ringSeconds() {
        return calls.ringSeconds();
    }

    public boolean heartbeat(String callId, String userId) {
        return calls.heartbeat(callId, userId);
    }

    /***
     *
     * @param callId unique call id
     * @param calleeId caller of this method (must match the call's "to" field)
     * @param accept true to answer, false to reject
     * @return true if the call moved out of the pending state.
     */
    public boolean answer(String callId, String calleeId, boolean accept) {
        Document call = calls.answer(callId, calleeId, accept).orElse(null);
        if (call == null) return false;
        notifier.dismissRing(calleeId, callId, accept);
        if (!accept) notifier.notifyHangup(call.getString("from"), calleeId, callId);
        return true;
    }

    /***
     *
     * @param callId unique call id
     * @param userId caller of this method (must be the call's caller or callee)
     * @return true if the call status was set to ended.
     */
    public boolean end(String callId, String userId) {
        return end(callId, userId, false);
    }

    public boolean end(String callId, String userId, boolean pendingOnly) {
        // An expired ringing dialog in another tab cannot tear down an accepted call.
        Document call = (pendingOnly ? calls.end(callId, userId, true) : calls.end(callId, userId)).orElse(null);
        if (call == null) return false;
        String from = call.getString("from");
        notifier.dismissRing(call.getString("to"), callId, false);
        notifier.notifyHangup(userId.equals(from) ? call.getString("to") : from, userId, callId);
        return true;
    }

    public record HistoryItem(String id, String peerId, String username, String avatar, String mode,
                              String createdAt, String status, boolean incoming, boolean missed) {}
    public record HistoryPage(List<HistoryItem> items, boolean hasMore) {}

    public HistoryPage history(String userId, String before, String beforeId, boolean missedOnly) {
        if ((before == null) != (beforeId == null) || (before != null
                && (before.isBlank() || beforeId.isBlank() || before.length() > 32 || beforeId.length() > 128))) {
            throw ApiException.badRequest("invalid call history cursor");
        }
        final int limit = 40;
        List<Document> rows = calls.history(userId, before, beforeId, missedOnly, limit + 1);
        var peers = new HashSet<String>();
        rows.forEach(row -> peers.add(peerId(row, userId)));
        var profiles = new HashMap<String, Document>();
        users.profilesVisibleTo(userId, peers, false).forEach(profile -> profiles.put(profile.getString("_id"), profile));
        return new HistoryPage(rows.stream().limit(limit).map(row -> {
            String peer = peerId(row, userId);
            Document profile = profiles.getOrDefault(peer, new Document());
            boolean incoming = userId.equals(row.getString("to"));
            boolean missed = incoming && CallRepository.STATUS_ENDED.equals(row.getString("status"))
                    && row.containsKey("mode") && !row.containsKey("answered_at");
            return new HistoryItem(row.getString("_id"), peer, profile.getString("username"),
                    profile.getString("profile_pic"), row.getString("mode"), row.getString("created_at"),
                    row.getString("status"), incoming, missed);
        }).toList(), rows.size() > limit);
    }

    private String peerId(Document call, String userId) {
        return call.getString(userId.equals(call.getString("from")) ? "to" : "from");
    }

    /***
     *
     * @param callId unique call id
     * @param userId caller of this method (must be involved in the call)
     * @return current call snapshot, or empty if the call is missing or the
     *         caller is not party to it.
     */
    public Optional<Map<String, Object>> status(String callId, String userId) {
        Document call = calls.findById(callId).orElse(null);
        if (call == null) return Optional.empty();
        String from = call.getString("from");
        String to = call.getString("to");
        if (!userId.equals(from) && !userId.equals(to)) return Optional.empty();
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("call_id", call.getString("_id"));
        info.put("from", from);
        info.put("to", to);
        info.put("status", call.getString("status"));
        info.put("created_at", call.getString("created_at"));
        info.put("updated_at", call.getString("updated_at"));
        users.profilesVisibleTo(userId, Set.of(peerId(call, userId)), false).stream().findFirst().ifPresent(profile -> {
            info.put("username", profile.getString("username"));
            info.put("avatar", profile.getString("profile_pic"));
        });
        return Optional.of(info);
    }
}
