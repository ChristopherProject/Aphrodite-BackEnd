package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Server-side push to a connected user's SSE stream. Used by services
 * (e.g. {@code ChatService.send}) to surface real-time events without polling.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RealtimeNotifier {

    private final SseSignalingHub hub;
    private final ObjectMapper mapper = new ObjectMapper();

    /***
     * @param toUserId recipient user id (push is no-op when offline)
     * @param fromUserId sender user id
     * @param messageId id of the freshly inserted message
     * @param preview short message body, truncated to 80 chars for the toast
     */
    public void notifyNewMessage(String toUserId, String fromUserId, String messageId, String preview) {
        ObjectNode env = mapper.createObjectNode();
        env.put("type", "new-message");
        env.put("from", fromUserId);
        env.put("message_id", messageId);
        env.put("preview", preview == null ? "" : preview.length() > 80 ? preview.substring(0, 77) + "..." : preview);
        if (!hub.pushToUser(toUserId, env)) {
            log.debug("notify push skipped — user {} offline", toUserId);
        }
    }
}
