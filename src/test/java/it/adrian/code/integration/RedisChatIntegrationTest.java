package it.adrian.code.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.signaling.RoomFanout;
import it.adrian.code.signaling.RedisChatRelay;
import it.adrian.code.signaling.RedisSecretRelay;
import it.adrian.code.signaling.SseSignalingHub;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class RedisChatIntegrationTest {
    private final String channel = "aphrodite:test:" + UUID.randomUUID();
    private final ObjectMapper mapper = new ObjectMapper();

    private RedisChatRelay start(AnnotationConfigApplicationContext node, SseSignalingHub hub) {
        TestPropertyValues.of("aphrodite.chat.redis.enabled=true", "aphrodite.chat.redis.channel=" + channel)
                .applyTo(node);
        node.registerBean(ObjectMapper.class, () -> mapper);
        node.registerBean(SseSignalingHub.class, () -> hub);
        node.registerBean(LettuceConnectionFactory.class, () -> new LettuceConnectionFactory("127.0.0.1", 6379));
        node.registerBean(ReactiveStringRedisTemplate.class,
                () -> new ReactiveStringRedisTemplate(node.getBean(LettuceConnectionFactory.class)));
        var groups = mock(GroupRepository.class);
        when(groups.memberIds("room")).thenReturn(java.util.List.of("carol"));
        when(hub.isOnline("carol")).thenReturn(true);
        node.registerBean(GroupRepository.class, () -> groups);
        node.register(RoomFanout.class, RedisChatRelay.class, RedisSecretRelay.class);
        node.refresh();
        return node.getBean(RedisChatRelay.class);
    }

    @Test
    void twoIndependentSubscribersReceiveOnlyRemoteNotifications() {
        var left = mock(SseSignalingHub.class);
        var right = mock(SseSignalingHub.class);
        try (var a = new AnnotationConfigApplicationContext(); var b = new AnnotationConfigApplicationContext()) {
            var sender = start(a, left);
            var receiver = start(b, right);
            var redis = a.getBean(ReactiveStringRedisTemplate.class);
            // Redis reports subscriber count on PUBLISH. Wait for both asynchronous subscriptions.
            await().atMost(Duration.ofSeconds(10)).until(() ->
                    Long.valueOf(2).equals(redis.convertAndSend(channel, "{}").block(Duration.ofSeconds(2))));

            String secretChannel = channel + ":secret";
            await().atMost(Duration.ofSeconds(10)).until(() ->
                    Long.valueOf(2).equals(redis.convertAndSend(secretChannel, "{}").block(Duration.ofSeconds(2))));
            var sealed = mapper.createObjectNode().put("type", "secret-message").put("from", "alice").put("to", "bob");
            sealed.putObject("payload").put("id", "sample").put("v", 2).put("iv", "sample").put("ciphertext", "opaque");
            when(right.hasChat("bob")).thenReturn(true);
            when(right.pushToUser("bob", sealed)).thenReturn(true);
            org.junit.jupiter.api.Assertions.assertTrue(a.getBean(RedisSecretRelay.class)
                    .send("bob", sealed.deepCopy().put("extra", "removed")));
            verify(right).pushToUser("bob", sealed);
            verify(left, never()).pushToUser(any(), any());

            var incoming = mapper.createObjectNode().put("type", "new-message")
                    .put("from", "alice").put("to", "bob").put("message_id", "42");
            sender.publish("bob", incoming.deepCopy().put("preview", "local only"));
            verify(right, timeout(5000)).pushToAll("bob", incoming);

            var change = incoming.deepCopy().put("type", "message-changed");
            receiver.publish("alice", change);
            verify(left, timeout(5000)).pushToAll("alice", change);
            verify(left, never()).pushToAll(eq("bob"), any());
            verify(right, never()).pushToAll(eq("alice"), any());

            sender.publishRoom(new RoomFanout.Change("room", true, "former"));
            var room = mapper.createObjectNode().put("type", "room-changed").put("room_id", "room").put("roster", true);
            verify(right, timeout(5000)).pushToAll("carol", room);
            verify(right, timeout(5000)).pushToAll("former", room);
            verify(left, never()).pushToAll("carol", room);
            var requests = mapper.createObjectNode().put("type", "contact-requests");
            receiver.publish("carol", requests.deepCopy().put("private", "not relayed"));
            verify(left, timeout(5000)).pushToAll("carol", requests);
        }
    }
}
