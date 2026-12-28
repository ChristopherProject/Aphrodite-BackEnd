package it.adrian.code.signaling;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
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
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;

/**
 * Redis rendezvous for authorized WebRTC frames. Discovery carries only the
 * recipient ID and routing metadata. A single node receives the SDP or ICE
 * payload and confirms whether its SSE write succeeded.
 */
@Component
@ConditionalOnProperty(name = "aphrodite.calls.redis.enabled", havingValue = "true")
@Slf4j
public class RedisCallRelay {

    private static final Duration ROUTE_TTL = Duration.ofHours(6);
    private final String node = UUID.randomUUID().toString();
    private final ReactiveStringRedisTemplate redis;
    private final SseSignalingHub hub;
    private final ObjectMapper mapper;
    private final String namespace;
    private final Duration timeout;
    private final Semaphore inFlight = new Semaphore(128);
    private final ConcurrentMap<String, Pending> pending = new ConcurrentHashMap<>();
    private Disposable subscription;

    private record Pending(String expectedNode, Sinks.One<String> response) {}

    public RedisCallRelay(ReactiveStringRedisTemplate redis, SseSignalingHub hub, ObjectMapper mapper,
                          @Value("${aphrodite.calls.redis.channel:aphrodite:${aphrodite.mongo.database:aphrodite}:calls}")
                          String namespace,
                          @Value("${aphrodite.calls.redis.timeout-ms:2000}") long timeoutMs) {
        this.redis = redis;
        this.hub = hub;
        this.mapper = mapper;
        this.namespace = namespace;
        this.timeout = Duration.ofMillis(Math.max(100, Math.min(5000, timeoutMs)));
    }

    private String inbox(String owner) {
        return namespace + ":node:" + owner;
    }

    private String route(String callId, String userId) {
        return namespace + ":route:" + callId + ":" + userId;
    }

    @PostConstruct
    void start() {
        subscription = Flux.defer(() -> redis.listenToChannel(namespace + ":find", inbox(node)))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(msg -> Mono.defer(() -> receive(msg.getChannel(), msg.getMessage()))
                        .subscribeOn(Schedulers.boundedElastic())
                        .onErrorResume(error -> {
                            log.warn("Call signal processing failed");
                            return Mono.empty();
                        }), 32)
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1))
                        .maxBackoff(Duration.ofSeconds(30))
                        .doBeforeRetry(retry -> log.warn("Redis call subscription disconnected, retrying")))
                .subscribe();
    }

    @PreDestroy
    void stop() {
        if (subscription != null) subscription.dispose();
        pending.values().forEach(waiter -> waiter.response.tryEmitEmpty());
    }

    /** Only the node holding the newly authenticated, call-bound SSE stream can move a route.
     * Never replay a possibly acknowledged SDP or ICE frame to another device. */
    public void resume(String callId, String userId) {
        if (!hub.isOnline(userId)) return;
        try {
            redis.opsForValue().set(route(callId, userId), node, ROUTE_TTL).block(timeout);
        } catch (RuntimeException unavailable) {
            // The browser keeps media alive and checks persistent state on reconnection.
            log.debug("Could not move call route while Redis is unavailable");
        }
    }

    /** Called on a servlet thread. One time budget covers discovery, routing and reply. */
    boolean send(String to, ObjectNode frame) {
        ObjectNode event = project(frame);
        if (event == null || !to.equals(event.path("to").asText()) || !inFlight.tryAcquire()) return false;
        try {
            String call = event.path("callId").asText();
            String from = event.path("from").asText();
            long until = System.currentTimeMillis() + timeout.toMillis();
            // The caller's HTTP request may be on a different node from its stream.
            Mono<?> remember = hub.isOnline(from)
                    ? redis.opsForValue().setIfAbsent(route(call, from), node, ROUTE_TTL) : Mono.empty();
            String key = route(call, to);
            return Boolean.TRUE.equals(remember.then(redis.opsForValue().get(key))
                    .switchIfEmpty(Mono.defer(() -> locate(to, key, until)))
                    .flatMap(owner -> deliver(owner, to, event, until))
                    .block(timeout));
        } catch (RuntimeException error) {
            // A lost ACK can follow a successful write. Never replay that frame.
            log.debug("Redis call signal was not acknowledged within the delivery budget");
            return false;
        } finally {
            inFlight.release();
        }
    }

    private Mono<String> locate(String to, String key, long until) {
        Mono<String> candidate = hub.isOnline(to) ? Mono.just(node)
                : request(null, to, null, until);
        // Concurrent ICE and offer requests can arrive at different app nodes.
        // Elect one owner for this call and recipient, then reuse it for hangup.
        return candidate.flatMap(owner -> redis.opsForValue().setIfAbsent(key, owner, ROUTE_TTL)
                .flatMap(won -> won ? Mono.just(owner) : redis.opsForValue().get(key)));
    }

    private Mono<Boolean> deliver(String owner, String to, ObjectNode event, long until) {
        if (node.equals(owner)) {
            return Mono.fromCallable(() -> System.currentTimeMillis() < until && hub.pushToUser(to, event))
                    .subscribeOn(Schedulers.boundedElastic());
        }
        return request(owner, to, event, until).map("ok"::equals);
    }

    // No recipient is considered reachable just because Redis has subscribers.
    private Mono<String> request(String owner, String to, ObjectNode event, long until) {
        return Mono.defer(() -> {
            String id = UUID.randomUUID().toString();
            Pending waiter = new Pending(owner, Sinks.one());
            pending.put(id, waiter);
            ObjectNode request = mapper.createObjectNode().put("id", id).put("source", node)
                    .put("to", to).put("until", until);
            if (event != null) request.set("event", event);
            String channel = owner == null ? namespace + ":find" : inbox(owner);
            return Mono.defer(() -> redis.convertAndSend(channel, request.toString()))
                    .flatMap(count -> count > 0 ? waiter.response.asMono() : Mono.<String>empty())
                    .doFinally(signal -> pending.remove(id));
        });
    }

    private Mono<Void> receive(String channel, String body) {
        JsonNode packet;
        try {
            packet = mapper.readTree(body);
        } catch (JsonProcessingException e) {
            return Mono.empty();
        }
        String id = packet.path("id").asText("");
        String source = packet.path("source").asText("");
        if (id.isBlank() || source.isBlank() || source.equals(node)) return Mono.empty();
        if (packet.has("reply")) {
            Pending waiter = pending.get(id);
            if (waiter != null && inbox(node).equals(channel)) {
                if (waiter.expectedNode == null && "online".equals(packet.path("reply").asText())) {
                    waiter.response.tryEmitValue(source);
                } else if (source.equals(waiter.expectedNode)) {
                    waiter.response.tryEmitValue(packet.path("reply").asText(""));
                }
            }
            return Mono.empty();
        }

        String to = packet.path("to").asText("");
        if (to.isBlank() || System.currentTimeMillis() >= packet.path("until").asLong()) return Mono.empty();
        String reply;
        if ((namespace + ":find").equals(channel)) {
            if (!hub.isOnline(to)) return Mono.empty();
            reply = "online";
        } else {
            ObjectNode event = project(packet.path("event"));
            if (!inbox(node).equals(channel) || event == null || !to.equals(event.path("to").asText())) {
                return Mono.empty();
            }
            reply = hub.pushToUser(to, event) ? "ok" : "offline";
        }
        ObjectNode ack = mapper.createObjectNode().put("id", id).put("source", node).put("reply", reply);
        return redis.convertAndSend(inbox(source), ack.toString()).timeout(timeout).then();
    }

    // Secrets and client transport metadata never belong on the call channel.
    private ObjectNode project(JsonNode frame) {
        String type = frame.path("type").asText("");
        String call = frame.path("callId").asText("");
        String from = frame.path("from").asText("");
        String to = frame.path("to").asText("");
        if (call.isBlank() || from.isBlank() || to.isBlank()) return null;
        ObjectNode event = mapper.createObjectNode().put("type", type).put("callId", call)
                .put("from", from).put("to", to);
        switch (type) {
            case "incoming-offer", "answer" -> {
                event.set("sdp", frame.path("sdp"));
                // Voice calls can negotiate a dormant video sender for optional
                // screen sharing without asking either party for camera access.
                if ("audio".equals(frame.path("mode").asText())) event.put("mode", "audio");
            }
            case "ice-candidate" -> event.set("candidate", frame.path("candidate"));
            case "hangup" -> { }
            default -> { return null; }
        }
        return event;
    }
}
