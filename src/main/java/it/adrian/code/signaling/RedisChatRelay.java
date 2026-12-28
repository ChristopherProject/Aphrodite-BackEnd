package it.adrian.code.signaling;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.LongAdder;

/** Best-effort cross-node invalidations for persisted conversations and contact requests. */
@Component
@ConditionalOnProperty(name = "aphrodite.chat.redis.enabled", havingValue = "true")
@Slf4j
public class RedisChatRelay implements MeterBinder {
    private final LongAdder published = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder dropped = new LongAdder();
    private final LongAdder retries = new LongAdder();

    @Override
    public void bindTo(MeterRegistry registry) {
        FunctionCounter.builder("aphrodite.chat.notifications", published, LongAdder::doubleValue)
                .tag("result", "published").register(registry);
        FunctionCounter.builder("aphrodite.chat.notifications", failed, LongAdder::doubleValue)
                .tag("result", "failed").register(registry);
        FunctionCounter.builder("aphrodite.chat.notifications", dropped, LongAdder::doubleValue)
                .tag("result", "dropped").register(registry);
        FunctionCounter.builder("aphrodite.chat.subscription.retries", retries, LongAdder::doubleValue)
                .register(registry);
    }

    private final String nodeId = UUID.randomUUID().toString();
    private final ReactiveStringRedisTemplate redis;
    private final SseSignalingHub hub;
    private final RoomFanout rooms;
    private final ObjectMapper mapper;
    private final String channel;
    private final Disposable.Composite subscriptions = Disposables.composite();
    private final Sinks.Many<String> outbound = Sinks.many().unicast()
            .onBackpressureBuffer(new ArrayBlockingQueue<>(256));

    public RedisChatRelay(ReactiveStringRedisTemplate redis, SseSignalingHub hub, ObjectMapper mapper, RoomFanout rooms,
                          @Value("${aphrodite.chat.redis.channel:aphrodite:${aphrodite.mongo.database:aphrodite}:direct-chat}")
                          String channel) {
        this.redis = redis;
        this.hub = hub;
        this.rooms = rooms;
        this.mapper = mapper;
        this.channel = channel;
    }

    @PostConstruct
    void start() {
        // Keep Redis latency and outages out of the HTTP request that already saved the message.
        subscriptions.add(outbound.asFlux()
                .publishOn(Schedulers.boundedElastic(), 1)
                .concatMap(body -> Mono.defer(() -> redis.convertAndSend(channel, body))
                        .timeout(Duration.ofSeconds(2))
                        .doOnNext(count -> published.increment())
                        .onErrorResume(error -> {
                            failed.increment();
                            log.debug("Redis chat publish failed, local delivery unaffected");
                            return Mono.empty();
                        }), 1)
                .subscribe());

        // Recreate the subscription after an outage. SSE writes must stay off Lettuce's I/O threads.
        subscriptions.add(Flux.defer(() -> redis.listenToChannel(channel).map(message -> message.getMessage()))
                .subscribeOn(Schedulers.boundedElastic())
                .publishOn(Schedulers.boundedElastic(), 256)
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1))
                        .maxBackoff(Duration.ofSeconds(30))
                        .doBeforeRetry(retry -> {
                            retries.increment();
                            log.warn("Redis chat subscription failed, reconnecting");
                        }))
                .subscribe(this::receive));
    }

    @PreDestroy
    void stop() {
        subscriptions.dispose();
    }

    public void publish(String userId, ObjectNode event) {
        ObjectNode envelope = project(userId, event);
        if (envelope == null) return;
        enqueue(envelope.put("target", userId));
    }

    public void publishRoom(RoomFanout.Change change) {
        ObjectNode envelope = change.frame();
        if (change.roster() && change.removed() != null) envelope.put("removed", change.removed());
        enqueue(envelope);
    }

    private synchronized void enqueue(ObjectNode envelope) {
        envelope.put("source", nodeId);
        if (outbound.tryEmitNext(envelope.toString()).isFailure()) {
            dropped.increment();
            log.debug("Redis chat queue unavailable, dropping notification");
        }
    }

    private void receive(String payload) {
        try {
            JsonNode envelope = mapper.readTree(payload);
            String source = envelope.path("source").asText("");
            if (source.isBlank() || nodeId.equals(source)) return;
            if ("room-changed".equals(envelope.path("type").textValue())) {
                String roomId = envelope.path("room_id").textValue();
                if (roomId == null || roomId.isBlank() || !envelope.path("roster").isBoolean()) return;
                boolean roster = envelope.path("roster").booleanValue();
                String removed = roster ? envelope.path("removed").textValue() : null;
                rooms.dispatch(new RoomFanout.Change(roomId, roster, removed));
                return;
            }
            String target = envelope.path("target").textValue();
            ObjectNode event = project(target, envelope);
            if (event != null) hub.pushToAll(target, event);
        } catch (JsonProcessingException | RuntimeException e) {
            log.debug("Ignoring invalid or undeliverable Redis chat notification");
        }
    }

    // Rebuild on both boundaries so previews, bodies and unrelated signal types cannot cross.
    private ObjectNode project(String target, JsonNode event) {
        if (target == null || target.isBlank()) return null;
        String type = event.path("type").textValue();
        if ("contact-requests".equals(type) || "activity".equals(type) || "login-change".equals(type))
            return mapper.createObjectNode().put("type", type);
        String from = event.path("from").textValue();
        String to = event.path("to").textValue();
        if (from == null || from.isBlank() || to == null || to.isBlank()
                || (!from.equals(target) && !to.equals(target))) return null;
        ObjectNode frame = mapper.createObjectNode().put("type", type).put("from", from).put("to", to);
        if ("chat-state".equals(type)) return frame;
        if ("chat-typing".equals(type) && to.equals(target) && event.path("typing").isBoolean()) {
            return frame.put("typing", event.path("typing").booleanValue());
        }
        if (!"new-message".equals(type) && !"message-changed".equals(type)) return null;
        String id = event.path("message_id").textValue();
        return id == null || id.isBlank() ? null : frame.put("message_id", id);
    }
}
