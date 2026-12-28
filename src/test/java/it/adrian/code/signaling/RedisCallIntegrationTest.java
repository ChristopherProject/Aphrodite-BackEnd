package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.config.AphroditeProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class RedisCallIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final String namespace = "aphrodite:test:calls:" + UUID.randomUUID();

    private class Node implements AutoCloseable {
        final LettuceConnectionFactory factory = new LettuceConnectionFactory("127.0.0.1", 6379);
        final ReactiveStringRedisTemplate redis;
        final RedisCallRelay bus;
        final RealtimeNotifier notifier;
        final List<ObjectNode> received = new CopyOnWriteArrayList<>();
        final SseSignalingHub hub = new SseSignalingHub(MAPPER, new AphroditeProperties()) {
            @Override
            public boolean pushToUser(String userId, ObjectNode event) {
                if (!super.pushToUser(userId, event)) return false;
                received.add(event);
                return true;
            }
        };

        Node(String user) {
            factory.afterPropertiesSet();
            redis = new ReactiveStringRedisTemplate(factory);
            bus = new RedisCallRelay(redis, hub, MAPPER, namespace, 2000);
            notifier = new RealtimeNotifier(hub, Optional.empty(), Optional.of(bus));
            hub.connect(user);
            bus.start();
        }

        @Override public void close() {
            bus.stop();
            hub.closeStreams();
            factory.destroy();
        }
    }

    private ObjectNode frame(String type, String from, String to) {
        return MAPPER.createObjectNode().put("type", type).put("from", from).put("to", to).put("callId", "7");
    }

    @Test
    void remoteOfferAnswerIceAndHangupUseOneStreamAndANegativeAckIsReported() {
        try (var a = new Node("alice"); var b = new Node("bob"); var c = new Node("bob")) {
            await().atMost(Duration.ofSeconds(10)).until(() -> Long.valueOf(3).equals(
                    a.redis.convertAndSend(namespace + ":find", "{}").block(Duration.ofSeconds(2))));
            var offer = frame("incoming-offer", "alice", "bob");
            offer.putObject("sdp").put("type", "offer").put("sdp", "test offer");
            assertTrue(a.bus.send("bob", offer.deepCopy().put("extra", "omit")));
            Node chosen = b.received.isEmpty() ? c : b;
            Node second = chosen == b ? c : b;
            assertEquals(List.of(offer), chosen.received);
            assertTrue(second.received.isEmpty());

            var answer = frame("answer", "bob", "alice");
            answer.putObject("sdp").put("type", "answer").put("sdp", "test answer");
            assertTrue(chosen.bus.send("alice", answer));
            assertEquals(List.of(answer), a.received);

            // HTTP can reach a third node where the recipient also has a tab open.
            var ice = frame("ice-candidate", "alice", "bob");
            ice.putObject("candidate").put("candidate", "test ICE");
            assertTrue(second.bus.send("bob", ice));
            a.notifier.notifyHangup("bob", "alice", "7");
            assertEquals(List.of(offer, ice, frame("hangup", "alice", "bob")), chosen.received);
            assertTrue(second.received.isEmpty());

            chosen.hub.closeStreams();
            assertFalse(a.bus.send("bob", ice));
            assertTrue(second.received.isEmpty());
            // A reconnected, authenticated client explicitly selects the replacement
            // stream before any new signals may be delivered to it.
            second.bus.resume("7", "bob");
            assertTrue(a.bus.send("bob", frame("hangup", "alice", "bob")));
            assertEquals(List.of(frame("hangup", "alice", "bob")), second.received);
            assertFalse(a.bus.send("offline", frame("hangup", "alice", "offline")));
        }
    }
}
