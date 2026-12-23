package it.adrian.code.service;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.repository.CallRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.signaling.SseSignalingHub;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class CallServiceTest {
    private final CallRepository calls = mock(CallRepository.class);
    private final SseSignalingHub hub = mock(SseSignalingHub.class);
    private final CallService service = new CallService(calls, null, null, null, null,
            new RealtimeNotifier(hub, Optional.empty(), Optional.empty()));
    private final Document call = new Document("from", "alice").append("to", "bob");

    @Test
    void rejectingNotifiesCallerEvenThoughClientRelayIsClosed() {
        when(calls.answer("123", "bob", false)).thenReturn(Optional.of(call));

        assertTrue(service.answer("123", "bob", false));
        verify(hub).pushToUser("alice", hangup("bob", "alice"));
    }

    @ParameterizedTest
    @CsvSource({"alice,bob", "bob,alice"})
    void endingNotifiesOnlyTheOtherParticipant(String who, String peer) {
        when(calls.end("123", who)).thenReturn(Optional.of(call));

        assertTrue(service.end("123", who));
        verify(hub).pushToUser(peer, hangup(who, peer));
        verifyNoMoreInteractions(hub);
    }

    @Test
    void acceptanceAndUnmatchedTransitionsSendNoHangup() {
        when(calls.answer("123", "bob", true)).thenReturn(Optional.of(call));

        assertTrue(service.answer("123", "bob", true));
        assertFalse(service.answer("123", "bob", false));
        assertFalse(service.end("123", "eve"));
        verifyNoInteractions(hub);
    }

    private ObjectNode hangup(String from, String to) {
        return JsonNodeFactory.instance.objectNode()
                .put("type", "hangup").put("callId", "123").put("from", from).put("to", to);
    }
}
