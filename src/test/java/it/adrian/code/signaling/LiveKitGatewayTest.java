package it.adrian.code.signaling;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import com.sun.net.httpserver.HttpServer;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.GroupRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.RestrictionService;
import it.adrian.code.service.SocialService;
import it.adrian.code.web.exception.ApiException;
import java.net.InetSocketAddress;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiveKitGatewayTest {
    private final String secret = UUID.randomUUID().toString();
    private final ObjectMapper json = new ObjectMapper();
    private final AphroditeProperties properties = new AphroditeProperties();

    private LiveKitGateway gateway(String url, String api, String key, String secret, RoomVideoService video,
                                   MongoDatabase database, int limit) {
        return new LiveKitGateway(url, api, key, secret, limit, properties, video, database, json);
    }

    @Test
    void meshWhenDisabledAndNoSilentFallbackOnInvalidConfiguration() {
        var video = mock(RoomVideoService.class);
        var mesh = gateway("", "", "", "", video, null, 24);
        assertFalse(mesh.enabled());
        assertEquals("", mesh.allowedOrigins());
        when(video.join("room", "user", 6)).thenReturn("seat");
        assertEquals(Map.of("session", "seat", "capacity", 6), mesh.join("room", "user"));
        for (String url : List.of("ws://video.example.com", "wss://bad.example/path", "wss://user@bad.example")) {
            assertThrows(IllegalStateException.class, () -> gateway(url, "", "key", secret, video, null, 24));
        }
        assertThrows(IllegalStateException.class, () -> gateway("wss://video.example.com", "", "key", "", video, null, 24));
        properties.getSecurity().setRequireTls(true);
        assertThrows(IllegalStateException.class,
                () -> gateway("ws://localhost:7880", "", "key", secret, video, null, 24));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
    void seventhMemberGetsOnlyTheirRoomAndRemovalRevokesMediaServerSide() throws Exception {
        var control = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var request = new AtomicReference<String>();
        control.createContext("/twirp/livekit.RoomService/RemoveParticipant", exchange -> {
            try {
                request.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(200, -1);
            } finally { exchange.close(); }
        });
        control.start();
        try (var client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000")) {
            var database = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
            try {
                var users = new UserRepository(database);
                var groups = new GroupRepository(database);
                String group = groups.create("owner", "Large meeting", "", false);
                var video = new RoomVideoService(database, groups, users, mock(SocialService.class),
                        new RestrictionService(users), mock(SseSignalingHub.class), mock(RealtimeNotifier.class));
                var gateway = gateway("ws://127.0.0.1:7880", "http://127.0.0.1:" + control.getAddress().getPort(),
                        "key", secret, video, database, 7);
                assertThrows(ApiException.class, () -> gateway.join(group, "nonmember"));
                gateway.join(group, "owner");
                for (String member : List.of("1", "2", "3", "4", "5", "6", "7")) {
                    groups.addMember(groups.findById(group).orElseThrow(), member);
                }
                for (String member : List.of("1", "2", "3", "4", "5")) gateway.join(group, member);
                var joined = gateway.join(group, "6");
                assertThrows(ApiException.class, () -> gateway.join(group, "7"));
                String seat = (String) joined.get("session");
                var admission = (Map<?,?>) joined.get("sfu");
                var jwt = JWT.require(Algorithm.HMAC256(secret)).withIssuer("key")
                        .build().verify((String) admission.get("token"));
                assertEquals(seat, jwt.getSubject());
                var videoGrant = jwt.getClaim("video").asMap();
                assertEquals("aphrodite-" + group, videoGrant.get("room"));
                assertEquals(true, videoGrant.get("roomJoin"));
                assertFalse(videoGrant.containsKey("roomAdmin"));
                assertTrue(jwt.getExpiresAt().getTime() - jwt.getIssuedAt().getTime() <= 40000);
                assertTrue(video.hasSeat(group, seat));
                assertTrue(groups.removeMember(group, "6"));
                assertFalse(video.hasSeat(group, seat));
                var grants = database.getCollection("sfu_grants");
                grants.updateOne(Filters.eq("_id", seat), Updates.combine(Updates.set("checkAt", new Date(0)),
                        Updates.set("expires", new Date(0))));
                gateway.reap();
                assertEquals(Map.of("room", "aphrodite-" + group, "identity", seat),
                        json.readValue(request.get(), Map.class));
                assertNull(grants.find(Filters.eq("_id", seat)).first());
            } finally { database.drop(); }
        } finally { control.stop(0); }
    }
}
