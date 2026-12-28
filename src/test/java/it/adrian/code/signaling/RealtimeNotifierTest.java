package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.service.WebPushService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RealtimeNotifierTest {
    private final SseSignalingHub hub = mock(SseSignalingHub.class);
    private final RedisChatRelay relay = mock(RedisChatRelay.class);
    private final RealtimeNotifier notifier = new RealtimeNotifier(hub, Optional.of(relay), Optional.empty());

    @Test
    void postsUseOneRoomEventAndOnlyIncomingRequestsEnqueueWebPush() {
        var events = mock(ApplicationEventPublisher.class);
        notifier.setApplicationEventPublisher(events);
        notifier.notifyRoom("g", false, null);
        var update = new RoomFanout.Change("g", false, null);
        verify(events).publishEvent(update);
        verify(relay).publishRoom(update);
        notifier.notifyRequests("alice", "bob");
        notifier.notifyRequests("alice", null);
        verify(hub, times(2)).pushToAll(eq("alice"), argThat(frame -> frame.size() == 1
                && "contact-requests".equals(frame.path("type").asText())));
        verify(events).publishEvent(new WebPushService.ContactRequest("alice", "bob"));
        verifyNoMoreInteractions(events, hub);
    }

    @Test
    void onlyNewIncomingMessagesEnqueuePushWithoutMessageBodies() {
        var events = mock(ApplicationEventPublisher.class);
        notifier.setApplicationEventPublisher(events);
        notifier.notifyNewMessage("bob", "alice", "m", "text");
        notifier.notifyChange("bob", "alice", "m");
        notifier.notifyNewMessage("alice", "alice", "n", "note");
        notifier.notifyTyping("alice", "bob", true);
        verify(events).publishEvent(new WebPushService.DirectMessage("bob", "alice"));
        verifyNoMoreInteractions(events);
    }

    @Test
    void preferenceInvalidationIsLocalToOwnerAndReceiptsCoalesceAcrossTabs() {
        notifier.notifyChatState("a", "b", false);
        verify(hub).pushToAll(eq("a"), argThat(frame -> "chat-state".equals(frame.path("type").asText())));
        verifyNoMoreInteractions(hub);
        clearInvocations(hub);
        notifier.notifyReceipts("a", Set.of("b", "c"));
        for (String id : Set.of("a", "b", "c")) verify(hub).pushToAll(eq(id), any());
        verifyNoMoreInteractions(hub);
    }

    @Test
    void senderSyncIsSilentAndIncomingToastHasABoundedPreview() {
        notifier.notifyNewMessage("bob", "alice", "m", "x".repeat(90));
        var incoming = ArgumentCaptor.forClass(ObjectNode.class);
        var outgoing = ArgumentCaptor.forClass(ObjectNode.class);
        verify(hub).pushToAll(eq("bob"), incoming.capture());
        verify(hub).pushToAll(eq("alice"), outgoing.capture());
        assertEquals("new-message", incoming.getValue().path("type").asText());
        assertEquals(80, incoming.getValue().path("preview").asText().length());
        assertEquals("message-changed", outgoing.getValue().path("type").asText());
        assertFalse(outgoing.getValue().has("preview"));
        verify(relay).publish("alice", outgoing.getValue());
        verify(relay).publish("bob", incoming.getValue());
    }

    @Test
    void selfNotesAreSentOnceAndCallsStayOnOneDevice() {
        notifier.notifyChange("alice", "alice", "note");
        verify(hub).pushToAll(eq("alice"), any());
        verify(relay).publish(eq("alice"), any());
        notifier.notifyHangup("alice", "bob", "call");
        verify(hub).pushToUser(eq("alice"), any());
        verifyNoMoreInteractions(hub, relay);
    }
}
