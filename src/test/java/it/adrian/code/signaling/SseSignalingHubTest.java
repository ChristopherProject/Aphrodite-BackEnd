package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.config.AphroditeProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class SseSignalingHubTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final SseSignalingHub hub = new SseSignalingHub(mapper, new AphroditeProperties());
    private final ObjectNode event = mapper.createObjectNode().put("type", "new-message");

    @Test
    void nonChatPagesReceiveCallsWithoutConsumingSecretMessages() {
        hub.connect("alice", true);
        var secret = mapper.createObjectNode().put("type", "secret-message");
        assertTrue(hub.pushToUser("alice", mapper.createObjectNode().put("type", "incoming-offer")));
        assertFalse(hub.pushToUser("alice", secret));
        assertFalse(hub.pushToAll("alice", event));
        hub.connect("alice");
        hub.connect("alice", true);
        assertTrue(hub.pushToUser("alice", secret));
        assertTrue(hub.pushToAll("alice", event));
    }

    @Test
    void chatReachesEveryTabOfTheRecipientButSignalingOnlyUsesTheNewest() throws IOException {
        try (var ignored = mockConstruction(SseEmitter.class)) {
            var first = hub.connect("alice");
            var second = hub.connect("alice");
            var other = hub.connect("bob");
            clearInvocations(first, second, other); // Ignore the initial connected event.

            assertTrue(hub.pushToAll("alice", event));
            assertTrue(hub.pushToUser("alice", mapper.createObjectNode().put("type", "offer")));
            verify(first).send(any(SseEventBuilder.class));
            verify(second, times(2)).send(any(SseEventBuilder.class));
            verifyNoInteractions(other);
            assertFalse(hub.pushToAll("offline", event));
        }
    }

    @Test
    void disconnectOnlyRemovesItsOwnTabAndRestoresThePreviousTarget() throws IOException {
        try (var ignored = mockConstruction(SseEmitter.class)) {
            var first = hub.connect("alice");
            var second = hub.connect("alice");
            var completed = ArgumentCaptor.forClass(Runnable.class);
            var timeout = ArgumentCaptor.forClass(Runnable.class);
            verify(second).onCompletion(completed.capture());
            verify(first).onTimeout(timeout.capture());
            clearInvocations(first, second);

            completed.getValue().run();
            completed.getValue().run();
            assertTrue(hub.isOnline("alice"));
            assertTrue(hub.pushToUser("alice", event));
            verify(first).send(any(SseEventBuilder.class));
            verifyNoInteractions(second);

            timeout.getValue().run();
            assertFalse(hub.isOnline("alice"));
            assertFalse(hub.pushToUser("alice", event));
        }
    }

    @Test
    void failedWritesDoNotBlockOtherTabsOrLeaveDeadStreamsRegistered() throws IOException {
        try (var ignored = mockConstruction(SseEmitter.class)) {
            var first = hub.connect("alice");
            var second = hub.connect("alice");
            var third = hub.connect("alice");
            clearInvocations(first, second, third);
            doThrow(new IOException()).when(third).send(any(SseEventBuilder.class));
            assertTrue(hub.pushToUser("alice", event));
            verify(third).complete();
            verify(second).send(any(SseEventBuilder.class));
            verifyNoInteractions(first);

            doThrow(new IllegalStateException()).when(second).send(any(SseEventBuilder.class));
            assertTrue(hub.pushToAll("alice", event));
            verify(second).complete();
            verify(first).send(any(SseEventBuilder.class));
            verify(third).send(any(SseEventBuilder.class));

            doThrow(new IOException()).when(first).send(any(SseEventBuilder.class));
            assertFalse(hub.pushToAll("alice", event));
            assertFalse(hub.isOnline("alice"));
        }
    }

    @Test
    void closingTheApplicationDisconnectsAllStreamsAndRejectsLateRegistrations() {
        try (var ignored = mockConstruction(SseEmitter.class)) {
            SseEmitter first, second, other;
            try (var context = new AnnotationConfigApplicationContext()) {
                context.registerBean(SseSignalingHub.class, () -> hub);
                context.refresh();
                first = hub.connect("alice");
                second = hub.connect("alice");
                other = hub.connect("bob");
                assertTrue(hub.isOnline("alice"));
                assertTrue(hub.isOnline("bob"));
            }
            verify(first).complete();
            verify(second).complete();
            verify(other).complete();
            verify(hub.connect("late")).complete();
            assertFalse(hub.isOnline("alice"));
            assertFalse(hub.isOnline("bob"));
            assertFalse(hub.isOnline("late"));
        }
    }
}
