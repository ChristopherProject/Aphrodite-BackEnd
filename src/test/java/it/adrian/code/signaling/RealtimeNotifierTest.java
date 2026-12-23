package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RealtimeNotifierTest {
    private final SseSignalingHub hub = mock(SseSignalingHub.class);
    private final RedisChatRelay relay = mock(RedisChatRelay.class);
    private final RealtimeNotifier notifier = new RealtimeNotifier(hub, Optional.of(relay), Optional.empty());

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
