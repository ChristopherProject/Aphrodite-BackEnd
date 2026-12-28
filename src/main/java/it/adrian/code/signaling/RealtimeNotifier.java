package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.service.WebPushService;
import it.adrian.code.service.NativePushService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ApplicationEventPublisherAware;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;

/** Single-device call control and multi-device direct chat notifications. */
@Component
@Slf4j
@RequiredArgsConstructor
public class RealtimeNotifier implements ApplicationEventPublisherAware {

    private final SseSignalingHub hub;
    private final Optional<RedisChatRelay> relay;
    private final Optional<RedisCallRelay> calls;
    private ApplicationEventPublisher events;

    @Override
    public void setApplicationEventPublisher(ApplicationEventPublisher publisher) {
        this.events = publisher;
    }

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
            enqueue(new WebPushService.DirectMessage(to, from));
        }
        // Synchronize the sender's other tabs without an incoming-message toast.
        deliver(from, event);
    }

    public void notifyChange(String from, String to, String messageId) {
        ObjectNode event = chatEvent(from, to, messageId);
        deliver(from, event);
        if (!from.equals(to)) deliver(to, event);
    }

    public void notifyRoom(String roomId, boolean roster, String removed) {
        var change = new RoomFanout.Change(roomId, roster, removed);
        enqueue(change);
        relay.ifPresent(bus -> bus.publishRoom(change));
    }

    /** A null sender only refreshes existing views (acceptance, dismissal or cancellation). */
    public void notifyRequests(String owner, String sender) {
        deliver(owner, JsonNodeFactory.instance.objectNode().put("type", "contact-requests"));
        if (sender != null) enqueue(new WebPushService.ContactRequest(owner, sender));
    }

    private void enqueue(Object event) {
        if (events == null) return;
        try {
            events.publishEvent(event);
        } catch (RuntimeException error) {
            // Persistence succeeded. A notification failure must never prompt a duplicate send.
            log.warn("Failed to enqueue a notification");
        }
    }

    public void ringing(String user, String peer, String callId) {
        enqueue(new NativePushService.IncomingCall(user, callId));
        enqueue(new it.adrian.code.service.PersonalService.Ring(user, peer));
    }

    public void dismissRing(String user, String callId, boolean answered) {
        enqueue(new NativePushService.DismissCall(user, callId, answered));
    }

    public void garden(String user) {
        activity(user);
        enqueue(new NativePushService.GardenAlert(user));
    }

    public void activity(String user) {
        deliver(user, JsonNodeFactory.instance.objectNode().put("type", "activity"));
    }

    public void devicesChanged(String user) {
        deliver(user, JsonNodeFactory.instance.objectNode().put("type", "login-change"));
    }

    public void loginChanged(String user, String newFamily) {
        devicesChanged(user);
        enqueue(new WebPushService.SignIn(user, newFamily));
    }

    public void notifyTyping(String from, String to, boolean typing) {
        deliver(to, JsonNodeFactory.instance.objectNode().put("type", "chat-typing")
                .put("from", from).put("to", to).put("typing", typing));
    }

    /** Receipt changes are visible to both sides, personal preferences only to their owner. */
    public void notifyChatState(String from, String to, boolean both) {
        ObjectNode event = JsonNodeFactory.instance.objectNode().put("type", "chat-state")
                .put("from", from).put("to", to);
        deliver(from, event);
        if (both && !from.equals(to)) deliver(to, event);
    }

    /** A batch needs one refresh in the reader's other tabs, not one per peer. */
    public void notifyReceipts(String owner, Set<String> peers) {
        if (peers.isEmpty()) return;
        if (peers.size() == 1) {
            notifyChatState(owner, peers.iterator().next(), true);
            return;
        }
        notifyChatState(owner, owner, false);
        for (String peer : peers) {
            if (!peer.equals(owner)) {
                deliver(peer, JsonNodeFactory.instance.objectNode().put("type", "chat-state")
                        .put("from", owner).put("to", peer));
            }
        }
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
