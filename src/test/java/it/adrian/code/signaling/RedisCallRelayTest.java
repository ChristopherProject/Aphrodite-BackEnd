package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.service.SignalingSecurityService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisCallRelayTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final SseSignalingHub hub = mock(SseSignalingHub.class);
    private final RedisCallRelay calls = mock(RedisCallRelay.class);
    private final RealtimeNotifier notifier = new RealtimeNotifier(hub, Optional.empty(), Optional.of(calls));
    private final SignalingSecurityService gate = mock(SignalingSecurityService.class);
    private final SignalingRelayService relay = new SignalingRelayService(gate, hub, notifier);

    private ObjectNode frame(String type) {
        return mapper.createObjectNode().put("type", type).put("from", "alice").put("to", "bob").put("callId", "7");
    }

    @Test
    void disabledByDefault() {
        new ApplicationContextRunner().withUserConfiguration(RedisCallRelay.class)
                .run(context -> assertTrue(context.getBeansOfType(RedisCallRelay.class).isEmpty()));
    }

    @Test
    void onlyApprovedCallsReachTheRouterAndOfflineDeliveryIsReported() {
        var offer = frame("incoming-offer");
        when(gate.verifyClientFrame("alice", offer)).thenReturn(offer);
        when(gate.authorizeRelay("alice", "bob", "incoming-offer", offer)).thenReturn(false, true, true);
        assertFalse(relay.relay("alice", offer).ok());
        verifyNoInteractions(hub, calls);

        when(calls.send("bob", offer)).thenReturn(false, true);
        var offline = relay.relay("alice", offer);
        assertTrue(offline.ok());
        assertFalse(offline.delivered());
        assertEquals("peer-unreachable", offline.event().path("type").asText());
        assertTrue(relay.relay("alice", offer).delivered());
        verifyNoInteractions(hub);
    }

    @Test
    void secretMessagesStayLocalEvenWhenTheCallRelayIsEnabled() {
        var secret = frame("secret-message");
        secret.putObject("payload").put("id", "item").put("ciphertext", "opaque").put("iv", "iv");
        when(gate.verifyClientFrame("alice", secret)).thenReturn(secret);
        when(gate.authorizeRelay("alice", "bob", "secret-message", secret)).thenReturn(true);
        assertFalse(relay.relay("alice", secret).delivered());
        verify(hub).pushToUser("bob", secret);
        verifyNoInteractions(calls);
    }

    @Test
    void terminalNotificationsUseTheSameRoute() {
        notifier.notifyHangup("bob", "alice", "7");
        verify(calls).send("bob", frame("hangup"));
        verifyNoInteractions(hub);
    }

    @Test
    @SuppressWarnings("unchecked")
    void subscriberCountAloneIsNotDeliveryAndAnUnacknowledgedFrameIsNotRetried() {
        var redis = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> values = mock(ReactiveValueOperations.class);
        var bus = new RedisCallRelay(redis, hub, mapper, "rtc", 250);
        assertFalse(bus.send("bob", frame("secret-message")));
        verifyNoInteractions(redis);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get("rtc:route:7:bob")).thenReturn(Mono.just("owner"));
        when(redis.convertAndSend(eq("rtc:node:owner"), anyString())).thenReturn(Mono.just(1L));
        assertTimeout(Duration.ofSeconds(3), () -> assertFalse(bus.send("bob", frame("hangup"))));
        verify(redis, times(1)).convertAndSend(eq("rtc:node:owner"), anyString());
        verify(hub, never()).pushToUser(any(), any());
    }
}
