package it.adrian.code.service;

import it.adrian.code.repository.CallRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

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
        restrictions.assertAllowed(callerId, RestrictionService.RESTRICT_CALL);
        if (users.findById(calleeId).isEmpty()) return Optional.empty();
        if (social.eitherBlocked(callerId, calleeId)) return Optional.empty();
        PrivacyService privacy = privacyProvider.getIfAvailable();
        boolean allowed = privacy == null
                ? social.areFriends(callerId, calleeId)
                : privacy.canSee(calleeId, callerId, PrivacyService.FIELD_CALLS);
        if (!allowed) return Optional.empty();
        return calls.tryCreate(callerId, calleeId);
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
        Document call = calls.end(callId, userId).orElse(null);
        if (call == null) return false;
        String from = call.getString("from");
        notifier.notifyHangup(userId.equals(from) ? call.getString("to") : from, userId, callId);
        return true;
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
        return Optional.of(info);
    }
}
