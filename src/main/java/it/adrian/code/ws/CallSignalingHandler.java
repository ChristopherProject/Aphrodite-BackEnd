package it.adrian.code.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.service.SignalingSecurityService;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebRTC signaling broker and opaque relay for secret-chat ciphertext.
 * Client frames are HMAC-authenticated (chain ratchet), call signaling is bound
 * to server call state, and secret envelopes are deduplicated against replay.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CallSignalingHandler extends TextWebSocketHandler {

    public static final String TYPE_SECRET_MESSAGE = "secret-message";

    private final Map<String, WebSocketSession> sessionsByUser = new ConcurrentHashMap<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private final SignalingSecurityService security;

    @Override
    public void afterConnectionEstablished(@NonNull WebSocketSession session) {
        String userId = userIdOf(session);
        if (userId == null) {
            try { session.close(CloseStatus.POLICY_VIOLATION); } catch (IOException ignored) {}
            return;
        }
        sessionsByUser.put(userId, session);
        log.debug("signaling: user {} connected", userId);
    }

    @Override
    protected void handleTextMessage(@NonNull WebSocketSession session, @NonNull TextMessage message) {
        try {
            JsonNode envelope = mapper.readTree(message.getPayload());
            String type = envelope.path("type").asText("");
            String to = envelope.path("to").asText(null);
            if (to == null) return;
            String fromId = userIdOf(session);
            if (fromId == null) return;

            ObjectNode relayBody;
            try {
                relayBody = security.verifyClientFrame(fromId, envelope);
            } catch (ApiException ex) {
                sendFrameError(session, fromId, to, ex.getMessage());
                return;
            }

            String relayType = relayBody.path("type").asText("");
            if (TYPE_SECRET_MESSAGE.equals(relayType) && !validateSecretEnvelope(relayBody)) {
                sendFrameError(session, fromId, to, "invalid secret-message envelope");
                return;
            }
            if (!security.authorizeRelay(fromId, to, relayType, relayBody)) {
                sendFrameError(session, fromId, to, "relay denied");
                return;
            }

            WebSocketSession peer = sessionsByUser.get(to);
            if (peer == null || !peer.isOpen()) {
                ObjectNode unreachable = mapper.createObjectNode();
                unreachable.put("type", "peer-unreachable");
                unreachable.put("to", fromId);
                unreachable.put("from", to);
                if (TYPE_SECRET_MESSAGE.equals(relayType)) {
                    unreachable.put("secret", true);
                }
                session.sendMessage(new TextMessage(unreachable.toString()));
                return;
            }
            relayBody.put("from", fromId);
            peer.sendMessage(new TextMessage(relayBody.toString()));
        } catch (IOException e) {
            log.warn("signaling: forward failed", e);
        }
    }

    @Override
    public void afterConnectionClosed(@NonNull WebSocketSession session, @NonNull CloseStatus status) {
        String userId = userIdOf(session);
        if (userId != null) {
            sessionsByUser.remove(userId, session);
            log.debug("signaling: user {} disconnected ({})", userId, status);
        }
    }

    /***
     * @param userId user id we want to push a message to
     * @return the live WebSocket session for that user, or null if offline.
     */
    public WebSocketSession sessionOf(String userId) {
        return sessionsByUser.get(userId);
    }

    private boolean validateSecretEnvelope(JsonNode envelope) {
        JsonNode payload = envelope.path("payload");
        if (!payload.isObject()) return false;
        return !payload.path("id").asText("").isBlank()
                && !payload.path("ciphertext").asText("").isBlank()
                && !payload.path("iv").asText("").isBlank();
    }

    private void sendFrameError(WebSocketSession session, String fromId, String to, String reason) throws IOException {
        ObjectNode err = mapper.createObjectNode();
        err.put("type", "ws-error");
        err.put("to", fromId);
        err.put("from", to);
        err.put("reason", reason);
        session.sendMessage(new TextMessage(err.toString()));
    }

    private String userIdOf(WebSocketSession session) {
        Object attr = session.getAttributes().get(SignalingHandshakeInterceptor.ATTR_USER_ID);
        return attr instanceof String s ? s : null;
    }
}
