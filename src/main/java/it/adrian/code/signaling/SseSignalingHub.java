package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.config.AphroditeProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Live SSE connections per user. Replaces the WebSocket session map — same
 * semantics: one active stream per user (new tab replaces the previous one).
 */
@Slf4j
@Component
public class SseSignalingHub {

    private final ConcurrentMap<String, SseEmitter> emitters = new ConcurrentHashMap<>();
    private final ObjectMapper mapper;
    private final long timeoutMs;

    public SseSignalingHub(ObjectMapper mapper, AphroditeProperties props) {
        this.mapper = mapper;
        this.timeoutMs = props.getSignaling().getMaxSessionIdleTimeoutMs();
    }

    // Complete long-lived requests before Tomcat starts waiting for them to drain.
    @EventListener(ContextClosedEvent.class)
    public void closeStreams() {
        emitters.forEach((userId, emitter) -> {
            if (emitters.remove(userId, emitter)) complete(emitter);
        });
    }

    private static void complete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (IllegalStateException e) {
            log.debug("SSE request already closed", e);
        }
    }

    /***
     * @param userId authenticated subscriber
     * @return emitter registered for push delivery
     */
    public SseEmitter connect(String userId) {
        SseEmitter emitter = new SseEmitter(timeoutMs);
        SseEmitter previous = emitters.put(userId, emitter);
        if (previous != null) complete(previous);
        Runnable detach = () -> emitters.remove(userId, emitter);
        emitter.onCompletion(detach);
        emitter.onTimeout(detach);
        emitter.onError(e -> detach.run());
        try {
            ObjectNode hello = mapper.createObjectNode();
            hello.put("type", "connected");
            sendRaw(emitter, hello);
        } catch (IOException e) {
            detach.run();
            emitter.completeWithError(e);
        }
        log.debug("signaling SSE: user {} connected", userId);
        return emitter;
    }

    /***
     * @param userId target user
     * @return true when the event was written to an open SSE stream
     */
    public boolean pushToUser(String userId, ObjectNode event) {
        SseEmitter emitter = emitters.get(userId);
        if (emitter == null) return false;
        try {
            sendRaw(emitter, event);
            return true;
        } catch (IOException | IllegalStateException e) {
            log.debug("signaling SSE push failed for {}", userId, e);
            emitters.remove(userId, emitter);
            complete(emitter);
            return false;
        }
    }

    /***
     * @param userId user to check
     * @return true when an SSE stream is registered
     */
    public boolean isOnline(String userId) {
        return emitters.containsKey(userId);
    }

    private void sendRaw(SseEmitter emitter, ObjectNode event) throws IOException {
        emitter.send(SseEmitter.event().name("signal").data(mapper.writeValueAsString(event)));
    }
}
