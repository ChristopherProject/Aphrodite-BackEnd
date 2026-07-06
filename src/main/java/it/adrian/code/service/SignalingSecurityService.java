package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CallRepository;
import it.adrian.code.repository.WsSecretReplayRepository;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.ws.CallSignalingHandler;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * WebSocket frame authentication, rate limiting, call-state gates, and
 * secret-message replay protection. Keeps {@link CallSignalingHandler}
 * focused on relay logic.
 */
@Service
@RequiredArgsConstructor
public class SignalingSecurityService {

    public static final String AUTH_FIELD = "_auth";
    private static final Set<String> CALL_TYPES = Set.of(
            "incoming-offer", "answer", "ice-candidate", "hangup");

    private final ChainKeyRatchetService chainRatchet;
    private final RateLimiter rateLimiter;
    private final AphroditeProperties props;
    private final SecretChatService secretChat;
    private final CallRepository calls;
    private final WsSecretReplayRepository secretReplay;

    /***
     * @return stripped envelope ready to relay, or throws {@link ApiException}.
     */
    public ObjectNode verifyClientFrame(String userId, JsonNode envelope) {
        if (!props.getChainRatchet().isEnabled()) {
            return envelope.deepCopy();
        }

        enforceWsRateLimit(userId);

        JsonNode auth = envelope.path(AUTH_FIELD);
        if (!auth.isObject()) {
            throw ApiException.unauthorized("missing ws authentication");
        }

        String keyId = auth.path("keyId").asText("");
        String indexHeader = auth.path("index").asText("");
        String timestampHeader = auth.path("timestamp").asText("");
        String signature = auth.path("signature").asText("");
        String nonce = auth.path("nonce").asText("");
        if (keyId.isBlank() || indexHeader.isBlank() || timestampHeader.isBlank()
                || signature.isBlank() || nonce.isBlank()) {
            throw ApiException.unauthorized("incomplete ws authentication");
        }

        int index;
        long timestamp;
        try {
            index = Integer.parseInt(indexHeader);
            timestamp = Long.parseLong(timestampHeader);
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("invalid ws index or timestamp");
        }
        if (index < 0) {
            throw ApiException.unauthorized("invalid ws index");
        }

        String type = envelope.path("type").asText("");
        String to = envelope.path("to").asText("");
        ObjectNode copy = envelope.deepCopy();
        copy.remove(AUTH_FIELD);
        String body = copy.toString();

        chainRatchet.verifyAndAdvanceWs(
                keyId, userId, index, timestamp, nonce, signature, type, to, body);
        return copy;
    }

    /***
     * @return true when the envelope may be relayed for its type.
     */
    public boolean authorizeRelay(String fromId, String toId, String type, JsonNode envelope) {
        if (CallSignalingHandler.TYPE_SECRET_MESSAGE.equals(type)) {
            return authorizeSecretRelay(fromId, toId, envelope);
        }
        if (CALL_TYPES.contains(type)) {
            return authorizeCallRelay(fromId, toId, type, envelope.path("callId").asText(null));
        }
        return false;
    }

    private boolean authorizeSecretRelay(String fromId, String toId, JsonNode envelope) {
        if (!secretChat.canRelay(fromId, toId)) return false;
        JsonNode payload = envelope.path("payload");
        if (!payload.isObject()) return false;
        String messageId = payload.path("id").asText("");
        if (messageId.isBlank()) return false;
        return secretReplay.tryConsume(fromId, messageId);
    }

    private boolean authorizeCallRelay(String fromId, String toId, String type, String callId) {
        if (callId == null || callId.isBlank()) return false;
        Document call = calls.findById(callId).orElse(null);
        if (call == null) return false;

        String callFrom = call.getString("from");
        String callTo = call.getString("to");
        if (!fromId.equals(callFrom) && !fromId.equals(callTo)) return false;
        if (!toId.equals(callFrom) && !toId.equals(callTo)) return false;
        if (toId.equals(fromId)) return false;

        String status = call.getString("status");
        return switch (type) {
            case "incoming-offer" ->
                    fromId.equals(callFrom) && CallRepository.STATUS_PENDING.equals(status);
            case "answer", "ice-candidate" ->
                    CallRepository.STATUS_PENDING.equals(status)
                            || CallRepository.STATUS_ANSWERED.equals(status);
            case "hangup" ->
                    !CallRepository.STATUS_ENDED.equals(status)
                            && !CallRepository.STATUS_REJECTED.equals(status);
            default -> false;
        };
    }

    private void enforceWsRateLimit(String userId) {
        AphroditeProperties.Signaling cfg = props.getSignaling();
        String rateKey = "ws-frame:" + userId;
        long remaining = rateLimiter.suspensionRemainingMs(rateKey);
        if (remaining > 0) {
            throw ApiException.tooMany("request rate exceeded");
        }
        if (!rateLimiter.tryAcquireOrSuspend(
                rateKey,
                cfg.getRateLimitMaxFrames(),
                cfg.getRateLimitWindowMs(),
                cfg.getRateLimitSuspensionMs())) {
            throw ApiException.tooMany("request rate exceeded");
        }
    }
}
