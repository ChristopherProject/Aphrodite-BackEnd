package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.ReactiveSubscription.ChannelMessage;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisChatRelayTest {
    private static final String CHANNEL = "aphrodite:test:direct-chat";
    private final ObjectMapper mapper = new ObjectMapper();
    private final ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
    private final SseSignalingHub hub = mock(SseSignalingHub.class);
    private final RoomFanout rooms = mock(RoomFanout.class);
    private final RedisChatRelay relay = new RedisChatRelay(redis, hub, mapper, rooms, CHANNEL);

    @AfterEach
    void close() {
        relay.stop();
    }

    private ObjectNode event(String type) {
        return mapper.createObjectNode().put("type", type).put("from", "alice")
                .put("to", "bob").put("message_id", "123");
    }

    @Test
    void disabledByDefaultWithoutRedisOrHubBeans() {
        new ApplicationContextRunner().withUserConfiguration(RedisChatRelay.class)
                .run(context -> assertTrue(context.getBeansOfType(RedisChatRelay.class).isEmpty()));
    }

    @Test
    void onlyChatMetadataCrossesNodesAndThePublisherIgnoresItsEcho() throws Exception {
        Sinks.Many<ChannelMessage<String, String>> inbound = Sinks.many().replay().limit(8);
        doReturn(inbound.asFlux()).when(redis).listenToChannel(CHANNEL);
        when(redis.convertAndSend(eq(CHANNEL), anyString())).thenReturn(Mono.just(1L));
        relay.start();
        relay.publish("bob", event("secret-message"));
        relay.publish("bob", event("hangup"));
        relay.publish("eve", event("new-message"));
        relay.publish("bob", event("new-message").put("preview", "private").put("message", "private"));

        var body = ArgumentCaptor.forClass(String.class);
        verify(redis, timeout(3000)).convertAndSend(eq(CHANNEL), body.capture());
        ObjectNode envelope = (ObjectNode) mapper.readTree(body.getValue());
        assertFalse(envelope.has("preview"));
        assertFalse(envelope.has("message"));
        assertEquals("bob", envelope.path("target").asText());
        assertFalse(envelope.path("source").asText().isBlank());

        // A final remote change confirms that the listener processed all preceding packets.
        String remote = event("message-changed").put("source", "other").put("target", "alice")
                .put("preview", "private").toString();
        String invalidTarget = event("new-message").put("source", "other").put("target", "eve").toString();
        String secret = event("secret-message").put("source", "other").put("target", "bob").toString();
        for (String payload : new String[]{body.getValue(), "invalid", invalidTarget, secret, remote}) {
            inbound.tryEmitNext(new ChannelMessage<>(CHANNEL, payload));
        }
        verify(hub, timeout(3000)).pushToAll("alice", event("message-changed"));
        verifyNoMoreInteractions(hub);

        // A separate node receives the published event and strips unrecognized fields on input.
        SseSignalingHub peer = mock(SseSignalingHub.class);
        RedisChatRelay other = new RedisChatRelay(redis, peer, mapper, rooms, CHANNEL);
        try {
            other.start();
            verify(peer, timeout(3000)).pushToAll("alice", event("message-changed"));
            verify(peer).pushToAll("bob", event("new-message"));
            verifyNoMoreInteractions(peer);
        } finally {
            other.stop();
        }
    }

    @Test
    void roomChangesPublishOnceWithoutMemberListsAndRefreshOnlyRemoteNodes() throws Exception {
        Sinks.Many<ChannelMessage<String, String>> inbound = Sinks.many().replay().limit(8);
        doReturn(inbound.asFlux()).when(redis).listenToChannel(CHANNEL);
        when(redis.convertAndSend(eq(CHANNEL), anyString())).thenReturn(Mono.just(1L));
        relay.start();
        relay.publishRoom(new RoomFanout.Change("room", false, null));
        relay.publish("bob", event("contact-requests").put("username", "Alice"));
        var body = ArgumentCaptor.forClass(String.class);
        verify(redis, timeout(3000).times(2)).convertAndSend(eq(CHANNEL), body.capture());
        var room = (ObjectNode) mapper.readTree(body.getAllValues().get(0));
        var contacts = (ObjectNode) mapper.readTree(body.getAllValues().get(1));
        assertEquals(4, room.size());
        assertEquals("room", room.path("room_id").textValue());
        assertEquals(3, contacts.size());
        assertEquals("bob", contacts.path("target").textValue());
        for (String local : body.getAllValues()) inbound.tryEmitNext(new ChannelMessage<>(CHANNEL, local));
        room.put("source", "different").put("removed", "not-a-recipient").put("message", "untrusted");
        inbound.tryEmitNext(new ChannelMessage<>(CHANNEL, room.toString()));
        room.put("roster", true).put("removed", "former");
        inbound.tryEmitNext(new ChannelMessage<>(CHANNEL, room.toString()));
        contacts.put("source", "different").put("from", "alice");
        inbound.tryEmitNext(new ChannelMessage<>(CHANNEL, contacts.toString()));
        verify(hub, timeout(3000)).pushToAll("bob", mapper.createObjectNode().put("type", "contact-requests"));
        verify(rooms).dispatch(new RoomFanout.Change("room", false, null));
        verify(rooms).dispatch(new RoomFanout.Change("room", true, "former"));
        verifyNoMoreInteractions(hub, rooms);
    }

    @Test
    void redisErrorsDoNotStopLaterPublications() {
        var metrics = new SimpleMeterRegistry();
        relay.bindTo(metrics);
        doReturn(Flux.never()).when(redis).listenToChannel(CHANNEL);
        when(redis.convertAndSend(eq(CHANNEL), anyString()))
                .thenThrow(new IllegalStateException("offline"))
                .thenReturn(Mono.error(new IllegalStateException("connection failed")))
                .thenReturn(Mono.just(1L));
        relay.start();
        for (int i = 0; i < 3; i++) relay.publish("alice", event("message-changed"));
        verify(redis, timeout(3000).times(3)).convertAndSend(eq(CHANNEL), anyString());
        org.awaitility.Awaitility.await().untilAsserted(() -> {
            assertEquals(2, metrics.get("aphrodite.chat.notifications").tag("result", "failed").functionCounter().count());
            assertEquals(1, metrics.get("aphrodite.chat.notifications").tag("result", "published").functionCounter().count());
            assertEquals(0, metrics.get("aphrodite.chat.notifications").tag("result", "dropped").functionCounter().count());
        });
        metrics.close();
    }

    @Test
    void typingAndStateFramesRelayOnlyMetadataToValidParticipants() throws Exception {
        doReturn(Flux.never()).when(redis).listenToChannel(CHANNEL);
        when(redis.convertAndSend(eq(CHANNEL), anyString())).thenReturn(Mono.just(1L));
        relay.start();
        relay.publish("alice", event("chat-typing").put("typing", true));
        relay.publish("eve", event("chat-state"));
        relay.publish("bob", event("chat-typing").put("typing", "true"));
        relay.publish("bob", event("chat-typing").put("typing", false).put("message", "private"));
        relay.publish("alice", event("chat-state").put("muted", true));
        var body = ArgumentCaptor.forClass(String.class);
        verify(redis, timeout(3000).times(2)).convertAndSend(eq(CHANNEL), body.capture());
        var indicator = mapper.readTree(body.getAllValues().get(0));
        assertTrue(indicator.path("typing").isBoolean());
        assertFalse(indicator.path("typing").booleanValue());
        assertFalse(indicator.has("message"));
        var state = mapper.readTree(body.getAllValues().get(1));
        assertEquals("chat-state", state.path("type").textValue());
        assertFalse(state.has("muted"));
        assertFalse(state.has("message_id"));
    }
}
