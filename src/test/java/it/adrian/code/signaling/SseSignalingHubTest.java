package it.adrian.code.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.config.AphroditeProperties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SseSignalingHubTest {

    @Test
    void closingTheApplicationDisconnectsAllStreams() {
        var hub = new SseSignalingHub(new ObjectMapper(), new AphroditeProperties());
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(SseSignalingHub.class, () -> hub);
            context.refresh();
            hub.connect("alice");
            hub.connect("bob");
            assertTrue(hub.isOnline("alice"));
            assertTrue(hub.isOnline("bob"));
        }
        assertFalse(hub.isOnline("alice"));
        assertFalse(hub.isOnline("bob"));
    }
}
