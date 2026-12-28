package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import it.adrian.code.config.AphroditeProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BooleanSupplier;

/** Live SSE connections on this node, newest first for single-device signaling. */
@Slf4j
@Component
public class SseSignalingHub implements MeterBinder {

    // Membership changes publish immutable snapshots. No registry lock is held during I/O.
    private final ConcurrentMap<String, List<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final ConcurrentMap<SseEmitter, BooleanSupplier> guards = new ConcurrentHashMap<>();
    private boolean closed;
    private final ObjectMapper mapper;
    private final long timeoutMs;
    private final AtomicInteger active = new AtomicInteger();
    private final LongAdder delivered = new LongAdder();
    private final LongAdder failed = new LongAdder();

    @Override
    public void bindTo(MeterRegistry registry) {
        registry.gauge("aphrodite.sse.connections", active);
        FunctionCounter.builder("aphrodite.sse.deliveries", delivered, LongAdder::doubleValue)
                .tag("result", "success").register(registry);
        FunctionCounter.builder("aphrodite.sse.deliveries", failed, LongAdder::doubleValue)
                .tag("result", "failure").register(registry);
    }

    public SseSignalingHub(ObjectMapper mapper, AphroditeProperties props) {
        this.mapper = mapper;
        this.timeoutMs = props.getSignaling().getMaxSessionIdleTimeoutMs();
    }

    private synchronized boolean register(String userId, SseEmitter emitter) {
        if (closed) return false;
        List<SseEmitter> streams = new ArrayList<>();
        streams.add(emitter);
        streams.addAll(emitters.getOrDefault(userId, List.of()));
        emitters.put(userId, List.copyOf(streams));
        active.incrementAndGet();
        return true;
    }

    private synchronized void detach(String userId, SseEmitter emitter) {
        guards.remove(emitter);
        List<SseEmitter> current = emitters.get(userId);
        if (current == null || !current.contains(emitter)) return;
        active.decrementAndGet();
        if (current.size() == 1) {
            emitters.remove(userId);
        } else {
            emitters.put(userId, current.stream().filter(stream -> stream != emitter).toList());
        }
    }

    // Complete long-lived requests before Tomcat starts waiting for them to drain.
    @EventListener(ContextClosedEvent.class)
    public void closeStreams() {
        List<List<SseEmitter>> pending;
        synchronized (this) {
            closed = true;
            pending = List.copyOf(emitters.values());
            emitters.clear();
            guards.clear();
            active.set(0);
        }
        pending.forEach(streams -> streams.forEach(SseSignalingHub::complete));
    }

    private static void complete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (IllegalStateException e) {
            log.debug("SSE request already closed", e);
        }
    }

    public SseEmitter connect(String userId) {
        return connect(userId, false);
    }

    // Non-chat views cannot decrypt secret messages or acknowledge their delivery.
    private static final class CallStream extends SseEmitter {
        CallStream(long timeoutMs) { super(timeoutMs); }
    }

    public SseEmitter connect(String userId, boolean callsOnly) {
        return connect(userId, callsOnly, () -> true);
    }

    public SseEmitter connect(String userId, boolean callsOnly, BooleanSupplier authorized) {
        SseEmitter emitter = callsOnly ? new CallStream(timeoutMs) : new SseEmitter(timeoutMs);
        guards.put(emitter, authorized);
        Runnable detach = () -> detach(userId, emitter);
        emitter.onCompletion(detach);
        emitter.onTimeout(detach);
        emitter.onError(e -> detach.run());
        if (!register(userId, emitter)) {
            guards.remove(emitter);
            complete(emitter);
            return emitter;
        }
        try {
            sendRaw(emitter, mapper.createObjectNode().put("type", "connected"));
        } catch (IOException | IllegalStateException e) {
            detach.run();
            emitter.completeWithError(e);
        }
        return emitter;
    }

    public boolean hasChat(String userId) {
        return emitters.getOrDefault(userId, List.of()).stream().anyMatch(stream -> !(stream instanceof CallStream));
    }

    /** WebRTC and secret messages target a single live connection. */
    public boolean pushToUser(String userId, ObjectNode event) {
        for (SseEmitter emitter : emitters.getOrDefault(userId, List.of())) {
            if (emitter instanceof CallStream && SignalingTypes.SECRET_MESSAGE.equals(event.path("type").asText())) continue;
            if (push(userId, emitter, event)) return true;
        }
        return false;
    }

    /** Non-chat views receive room/contact invalidations but never direct conversation bodies. */
    public boolean pushToAll(String userId, ObjectNode event) {
        boolean delivered = false;
        for (SseEmitter emitter : emitters.getOrDefault(userId, List.of())) {
            if (emitter instanceof CallStream && !isSharedUpdate(event)) continue;
            if (push(userId, emitter, event)) delivered = true;
        }
        return delivered;
    }

    private boolean isSharedUpdate(ObjectNode event) {
        String type = event.path("type").asText();
        return "room-changed".equals(type) || "contact-requests".equals(type) || "activity".equals(type)
                || "login-change".equals(type);
    }

    private boolean push(String userId, SseEmitter emitter, ObjectNode event) {
        try {
            // The request may outlive a session revoked on a different node.
            BooleanSupplier guard = guards.get(emitter);
            if (guard == null || !guard.getAsBoolean()) {
                detach(userId, emitter);
                complete(emitter);
                return false;
            }
            sendRaw(emitter, event);
            delivered.increment();
            return true;
        } catch (IOException | RuntimeException e) {
            failed.increment();
            log.debug("signaling SSE push failed for {}", userId, e);
            detach(userId, emitter);
            complete(emitter);
            return false;
        }
    }

    public boolean isOnline(String userId) {
        return emitters.containsKey(userId);
    }

    private void sendRaw(SseEmitter emitter, ObjectNode event) throws IOException {
        emitter.send(SseEmitter.event().name("signal").data(mapper.writeValueAsString(event)));
    }
}
