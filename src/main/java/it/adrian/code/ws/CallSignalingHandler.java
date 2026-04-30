package it.adrian.code.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
 * WebRTC signaling broker. Each client authenticates during handshake via
 * {@link SignalingHandshakeInterceptor}; the userId is stored in the session
 * attributes. Clients send JSON envelopes shaped like {@code {type, to,
 * payload}}; the broker stamps {@code from} server-side (the authenticated
 * peer cannot impersonate someone else) and forwards to the addressed peer.
 */
@Slf4j
@Component
public class CallSignalingHandler extends TextWebSocketHandler {

    private final Map<String, WebSocketSession> sessionsByUser = new ConcurrentHashMap<>();
    private final ObjectMapper mapper = new ObjectMapper();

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
            String to = envelope.path("to").asText(null);
            if (to == null) return;
            String fromId = userIdOf(session);
            if (fromId == null) return;
            WebSocketSession peer = sessionsByUser.get(to);
            if (peer == null || !peer.isOpen()) {
                ObjectNode unreachable = mapper.createObjectNode();
                unreachable.put("type", "peer-unreachable");
                unreachable.put("to", fromId);
                unreachable.put("from", to);
                session.sendMessage(new TextMessage(unreachable.toString()));
                return;
            }
            if (envelope instanceof ObjectNode obj) {
                obj.put("from", fromId);
            }
            peer.sendMessage(new TextMessage(envelope.toString()));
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

    private String userIdOf(WebSocketSession session) {
        Object attr = session.getAttributes().get(SignalingHandshakeInterceptor.ATTR_USER_ID);
        return attr instanceof String s ? s : null;
    }

    /***
     *
     * @param userId user id we want to push a message to
     * @return the live WebSocket session for that user, or null if offline.
     */
    public WebSocketSession sessionOf(String userId) {
        return sessionsByUser.get(userId);
    }
}
