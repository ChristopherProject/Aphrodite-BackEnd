package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/** Discover chat streams without broadcasting the payload, then unicast to one replica.
 * Pub/Sub is ephemeral. Only an acknowledged SSE write counts as delivered. */
@Component
@ConditionalOnProperty(name = "aphrodite.chat.redis.enabled", havingValue = "true")
public class RedisSecretRelay {
    private final ReactiveStringRedisTemplate redis;
    private final SseSignalingHub hub;
    private final ObjectMapper mapper;
    private final String discovery;
    private final String node = UUID.randomUUID().toString();
    private final Semaphore permits = new Semaphore(128);
    private static class Pending {
        final String target;
        volatile String owner;
        final Sinks.One<String> selected = Sinks.one();
        final Sinks.One<Boolean> ack = Sinks.one();
        Pending(String target) { this.target = target; }
    }
    private final ConcurrentHashMap<String, Pending> requests = new ConcurrentHashMap<>();
    private Disposable subscription;

    public RedisSecretRelay(ReactiveStringRedisTemplate redis, SseSignalingHub hub, ObjectMapper mapper,
            @Value("${aphrodite.chat.redis.channel:aphrodite:${aphrodite.mongo.database:aphrodite}:direct-chat}") String channel) {
        this.redis = redis;
        this.hub = hub;
        this.mapper = mapper;
        this.discovery = channel + ":secret";
    }

    @PostConstruct
    void start() {
        subscription = Flux.defer(() -> redis.listenToChannel(discovery, discovery + ":" + node))
                .publishOn(Schedulers.boundedElastic(), 64)
                .flatMap(msg -> receive(msg.getChannel(), msg.getMessage()).onErrorResume(ignore -> Mono.empty()), 32)
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1)).maxBackoff(Duration.ofSeconds(15)))
                .subscribe();
    }

    @PreDestroy void stop() { subscription.dispose(); }

    private ObjectNode frame(String id, String type, String to, long deadline) {
        return mapper.createObjectNode().put("id", id).put("type", type).put("source", node)
                .put("to", to).put("deadline", deadline);
    }

    public boolean send(String to, ObjectNode verified) {
        if (!SignalingTypes.SECRET_MESSAGE.equals(verified.path("type").asText())
                || !to.equals(verified.path("to").asText()) || !permits.tryAcquire()) return false;
        String id = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + 2000;
        var pending = new Pending(to);
        requests.put(id, pending);
        try {
            return Boolean.TRUE.equals(redis.convertAndSend(discovery, frame(id, "find", to, deadline).toString())
                    .flatMap(count -> count < 2 ? Mono.<String>empty() : pending.selected.asMono())
                    .flatMap(destination -> {
                        pending.owner = destination;
                        ObjectNode post = frame(id, "push", to, deadline).put("from", verified.path("from").asText());
                        var payload = post.putObject("payload");
                        for (String key : new String[]{"id", "v", "timestamp", "iv", "ciphertext"}) {
                            if (verified.path("payload").has(key)) payload.set(key, verified.path("payload").get(key));
                        }
                        return redis.convertAndSend(discovery + ":" + destination, post.toString())
                                .then(pending.ack.asMono());
                    }).block(Duration.ofSeconds(2)));
        } catch (RuntimeException unavailable) {
            return false;
        } finally {
            requests.remove(id);
            permits.release();
        }
    }

    private Mono<Long> receive(String channel, String body) {
        try {
            var data = mapper.readTree(body);
            String source = data.path("source").asText(), id = data.path("id").asText();
            String to = data.path("to").asText(), type = data.path("type").asText();
            long until = data.path("deadline").asLong();
            if (source.equals(node) || source.length() != 36 || id.length() != 36 || to.isBlank()
                    || until < System.currentTimeMillis()) return Mono.empty();
            String reply = discovery + ":" + source;
            if (discovery.equals(channel)) {
                if ("find".equals(type) && hub.hasChat(to))
                    return redis.convertAndSend(reply, frame(id, "found", to, until).toString());
            } else if ("push".equals(type) && data.path("payload").isObject()) {
                ObjectNode secret = mapper.createObjectNode().put("type", SignalingTypes.SECRET_MESSAGE)
                        .put("to", to).put("from", data.path("from").asText());
                secret.set("payload", data.path("payload"));
                boolean sent = hub.pushToUser(to, secret);
                return redis.convertAndSend(reply, frame(id, "ack", to, until).put("sent", sent).toString());
            } else {
                var req = requests.get(id);
                if (req != null && req.target.equals(to)) {
                    if ("found".equals(type)) req.selected.tryEmitValue(source);
                    if ("ack".equals(type) && source.equals(req.owner))
                        req.ack.tryEmitValue(data.path("sent").asBoolean());
                }
            }
        } catch (Exception ignore) { /* Drop malformed events without logging message data. */ }
        return Mono.empty();
    }
}
