package it.adrian.code.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;

/**
 * Server-side push to a connected user's WebSocket session. Used by services
 * (e.g. {@code ChatService.send}) to surface real-time events to the
 * recipient's browser without polling.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RealtimeNotifier {

    private final CallSignalingHandler sessions;
    private final ObjectMapper mapper = new ObjectMapper();

    /***
     *
     * @param toUserId recipient user id (push is no-op when offline)
     * @param fromUserId sender user id
     * @param messageId id of the freshly inserted message
     * @param preview short message body, truncated to 80 chars for the toast
     */
    public void notifyNewMessage(String toUserId, String fromUserId, String messageId, String preview) {
        WebSocketSession session = sessions.sessionOf(toUserId);
        if (session == null || !session.isOpen()) return;
        ObjectNode env = mapper.createObjectNode();
        env.put("type", "new-message");
        env.put("from", fromUserId);
        env.put("message_id", messageId);
        env.put("preview", preview == null ? "" : preview.length() > 80 ? preview.substring(0, 77) + "..." : preview);
        try {
            session.sendMessage(new TextMessage(env.toString()));
        } catch (IOException e) {
            log.debug("notify push failed", e);
        }
    }
}
