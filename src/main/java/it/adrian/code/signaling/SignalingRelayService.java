package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.service.SignalingSecurityService;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Validates and relays signed signaling envelopes over SSE (same security
 * gates as the former WebSocket handler: ratchet, replay dedup, call state).
 */
@Service
@RequiredArgsConstructor
public class SignalingRelayService {

    private final SignalingSecurityService security;
    private final SseSignalingHub hub;
    private final RealtimeNotifier notifier;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RedisSecretRelay remote;
    private final ObjectMapper mapper = new ObjectMapper();

    /***
     * @param fromId authenticated sender
     * @param envelope client envelope (may include {@code _auth})
     * @return delivery outcome for the HTTP caller
     */
    public RelayOutcome relay(String fromId, JsonNode envelope) {
        String to = envelope.path("to").asText(null);
        if (to == null || to.isBlank()) {
            throw ApiException.badRequest("missing recipient");
        }

        ObjectNode relayBody;
        try {
            relayBody = security.verifyClientFrame(fromId, envelope);
        } catch (ApiException ex) {
            return RelayOutcome.failed(ex.getMessage());
        }

        String relayType = relayBody.path("type").asText("");
        if (SignalingTypes.SECRET_MESSAGE.equals(relayType) && !validateSecretEnvelope(relayBody)) {
            return RelayOutcome.failed("invalid secret-message envelope");
        }
        if (!security.authorizeRelay(fromId, to, relayType, relayBody)) {
            return RelayOutcome.failed("relay denied");
        }

        relayBody.put("from", fromId);
        boolean delivered = SignalingTypes.SECRET_MESSAGE.equals(relayType)
                ? hub.pushToUser(to, relayBody) || (remote != null && remote.send(to, relayBody))
                : notifier.notifyCall(to, relayBody);
        if (delivered) {
            return RelayOutcome.okDelivered();
        }

        ObjectNode unreachable = mapper.createObjectNode();
        unreachable.put("type", SignalingTypes.PEER_UNREACHABLE);
        unreachable.put("to", fromId);
        unreachable.put("from", to);
        if (SignalingTypes.SECRET_MESSAGE.equals(relayType)) {
            unreachable.put("secret", true);
        }
        return RelayOutcome.peerUnreachable(unreachable);
    }

    /** Push a server-originated event (e.g. new-message toast). */
    public void pushServerEvent(String userId, ObjectNode event) {
        hub.pushToUser(userId, event);
    }

    private boolean validateSecretEnvelope(JsonNode envelope) {
        JsonNode payload = envelope.path("payload");
        if (!payload.isObject()) return false;
        return !payload.path("id").asText("").isBlank()
                && !payload.path("ciphertext").asText("").isBlank()
                && !payload.path("iv").asText("").isBlank();
    }

    public record RelayOutcome(boolean ok, boolean delivered, ObjectNode event, String error) {
        public static RelayOutcome okDelivered() {
            return new RelayOutcome(true, true, null, null);
        }

        public static RelayOutcome peerUnreachable(ObjectNode event) {
            return new RelayOutcome(true, false, event, null);
        }

        public static RelayOutcome failed(String message) {
            return new RelayOutcome(false, false, null, message);
        }
    }
}
