package it.adrian.code.load;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.signaling.SseSignalingHub;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The only target is this test's own loopback Tomcat on a kernel-assigned port. */
@EnabledIfEnvironmentVariable(named = "APHRODITE_LOAD", matches = "true")
class SseLoadTest {
    private static final int CLIENTS = 2_000;
    private static final int ROUNDS = 3;

    @TestConfiguration
    @EnableWebMvc
    static class Fixture {
        @Bean SseSignalingHub hub() {
            return new SseSignalingHub(new ObjectMapper(), new AphroditeProperties());
        }
        @Bean Events events(SseSignalingHub hub) { return new Events(hub); }
    }

    @RestController
    static class Events {
        private final SseSignalingHub hub;
        Events(SseSignalingHub hub) { this.hub = hub; }

        @GetMapping(value = "/events/{id}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        SseEmitter stream(@PathVariable("id") String id) { return hub.connect(id); }
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void simultaneousConnectionsAndMeasuredDelivery() throws Exception {
        var context = new AnnotationConfigWebApplicationContext();
        context.register(Fixture.class);
        var factory = new TomcatServletWebServerFactory(0);
        factory.setAddress(InetAddress.getByName("127.0.0.1"));
        var server = factory.getWebServer(servletContext -> {
            var servlet = servletContext.addServlet("events", new DispatcherServlet(context));
            servlet.setAsyncSupported(true);
            servlet.setLoadOnStartup(1);
            servlet.addMapping("/");
        });
        var streams = new ArrayList<BufferedReader>(CLIENTS);
        var metrics = new SimpleMeterRegistry();
        try {
            server.start();
            var hub = context.getBean(SseSignalingHub.class);
            hub.bindTo(metrics);
            var active = metrics.get("aphrodite.sse.connections").gauge();
            var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5)).build();
            String base = "http://127.0.0.1:" + server.getPort() + "/events/";
            long start = System.nanoTime();
            for (int i = 0; i < CLIENTS; i++) {
                var request = HttpRequest.newBuilder(URI.create(base + i)).timeout(Duration.ofSeconds(10)).build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
                streams.add(reader);
                assertEquals(200, response.statusCode());
                assertEquals("{\"type\":\"connected\"}", data(reader));
            }
            long opened = System.nanoTime();
            assertEquals(CLIENTS, active.value());
            var json = new ObjectMapper();
            long[] sent = new long[CLIENTS];
            long[] delay = new long[CLIENTS * ROUNDS];
            for (int round = 0; round < ROUNDS; round++) {
                for (int id = 0; id < CLIENTS; id++) {
                    var event = json.createObjectNode().put("type", "message-changed")
                            .put("message_id", round + "-" + id);
                    sent[id] = System.nanoTime();
                    assertTrue(hub.pushToAll(Integer.toString(id), event));
                }
                for (int id = 0; id < CLIENTS; id++) {
                    String payload = data(streams.get(id));
                    delay[round * CLIENTS + id] = System.nanoTime() - sent[id];
                    assertEquals(round + "-" + id, json.readTree(payload).path("message_id").asText());
                }
            }
            long done = System.nanoTime();
            Arrays.sort(delay);
            assertEquals(CLIENTS, active.value());
            assertEquals(delay.length, metrics.get("aphrodite.sse.deliveries").tag("result", "success").functionCounter().count());
            assertEquals(0, metrics.get("aphrodite.sse.deliveries").tag("result", "failure").functionCounter().count());
            hub.closeStreams();
            assertEquals(0, active.value());
            System.out.printf(Locale.ROOT,
                    "SSE_LOAD connections=%d delivered=%d open_ms=%.1f rounds_ms=%.1f batch_p50_ms=%.2f batch_p95_ms=%.2f final_active=0%n",
                    CLIENTS, delay.length, (opened - start) / 1e6, (done - opened) / 1e6,
                    delay[delay.length / 2] / 1e6, delay[delay.length * 95 / 100] / 1e6);
        } finally {
            try {
                if (context.isActive()) context.getBean(SseSignalingHub.class).closeStreams();
                for (var stream : streams) stream.close();
            } finally {
                server.stop();
                context.close();
                metrics.close();
            }
        }
    }

    private static String data(BufferedReader reader) throws IOException {
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.startsWith("data:")) return line.substring(5).stripLeading();
        }
        throw new IOException("SSE stream closed before the expected event");
    }
}
