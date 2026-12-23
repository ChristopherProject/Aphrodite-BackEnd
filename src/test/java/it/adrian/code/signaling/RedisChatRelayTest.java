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
    private final RedisChatRelay relay = new RedisChatRelay(redis, hub, mapper, CHANNEL);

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
        RedisChatRelay other = new RedisChatRelay(redis, peer, mapper, CHANNEL);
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
}
