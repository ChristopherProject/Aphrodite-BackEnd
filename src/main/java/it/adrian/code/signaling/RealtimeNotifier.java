package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Single-device call control and multi-device direct chat notifications. */
@Component
@RequiredArgsConstructor
public class RealtimeNotifier {

    private final SseSignalingHub hub;
    private final Optional<RedisChatRelay> relay;
    private final Optional<RedisCallRelay> calls;

    public void notifyHangup(String toUserId, String fromUserId, String callId) {
        ObjectNode env = JsonNodeFactory.instance.objectNode();
        env.put("type", "hangup");
        env.put("to", toUserId);
        env.put("from", fromUserId);
        env.put("callId", callId);
        notifyCall(toUserId, env);
    }

    boolean notifyCall(String to, ObjectNode frame) {
        return calls.map(bus -> bus.send(to, frame)).orElseGet(() -> hub.pushToUser(to, frame));
    }

    public void notifyNewMessage(String to, String from, String messageId, String preview) {
        ObjectNode event = chatEvent(from, to, messageId);
        if (!to.equals(from)) {
            ObjectNode incoming = event.deepCopy().put("type", "new-message");
            if (preview != null) {
                incoming.put("preview", preview.length() > 80 ? preview.substring(0, 77) + "..." : preview);
            }
            deliver(to, incoming);
        }
        // Synchronize the sender's other tabs without an incoming-message toast.
        deliver(from, event);
    }

    public void notifyChange(String from, String to, String messageId) {
        ObjectNode event = chatEvent(from, to, messageId);
        deliver(from, event);
        if (!from.equals(to)) deliver(to, event);
    }

    private ObjectNode chatEvent(String from, String to, String messageId) {
        return JsonNodeFactory.instance.objectNode().put("type", "message-changed")
                .put("from", from).put("to", to).put("message_id", messageId);
    }

    private void deliver(String userId, ObjectNode event) {
        hub.pushToAll(userId, event);
        relay.ifPresent(bus -> bus.publish(userId, event));
    }
}
