package it.adrian.code.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.CallRepository;
import it.adrian.code.repository.CollectionNames;
import it.adrian.code.repository.DirectStateRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.signaling.SseSignalingHub;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "APHRODITE_INTEGRATION", matches = "true")
class NativePushIntegrationTest {
    private final String token = "ab".repeat(32);
    private final NativePushGateway gateway = mock(NativePushGateway.class);
    private final DirectStateRepository preferences = mock(DirectStateRepository.class);
    private MongoClient client;
    private MongoDatabase db;
    private MongoCollection<Document> devices;
    private NativePushService service;
    private RefreshTokenRepository sessions;
    private CallRepository calls;

    @BeforeEach
    void prepare() {
        client = MongoClients.create("mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        db = client.getDatabase("aphrodite_test_" + UUID.randomUUID());
        devices = db.getCollection(CollectionNames.NATIVE_PUSH);
        sessions = new RefreshTokenRepository(db);
        sessions.issue("bob", "phone", 600, "iPhone");
        sessions.issue("bob", "tablet", 600, "Android");
        sessions.issue("alice", "other", 600, "Android");
        calls = new CallRepository(db, 60);
        when(gateway.capabilities()).thenReturn(Map.of("apns", true, "voip", true, "fcm", true));
        service = new NativePushService(db, sessions, preferences, calls, gateway, new RateLimiter());
    }

    @AfterEach
    void cleanup() {
        if (service != null) service.close();
        db.drop();
        client.close();
    }

    @Test
    void replaceIsBoundToOneSessionAndProviderAndRevocationErasesRegistrations() throws Exception {
        var device = new NativePushService.Device("apns", token, "it");
        assertThrows(ApiException.class, () -> service.subscribe("alice", "phone", device));
        service.subscribe("bob", "phone", device);
        service.subscribe("bob", "phone", device);
        assertThrows(ApiException.class, () -> service.subscribe("alice", "other", device));
        var previous = devices.find().first();
        assertNotNull(previous);
        service.subscribe("bob", "phone", new NativePushService.Device("apns", "cd".repeat(32), "en"));
        service.deliver(previous, "message", null);
        verify(gateway, never()).send(anyString(), anyString(), anyString(), anyMap());
        service.unsubscribe("bob", "phone", device);
        service.unsubscribe("bob", "tablet", new NativePushService.Device("apns", null, null));
        assertEquals(1, devices.countDocuments());
        service.subscribe("bob", "phone", new NativePushService.Device("voip", token, "it"));
        service.subscribe("bob", "tablet", new NativePushService.Device("fcm", token, "it"));
        assertEquals(3, devices.countDocuments());
        sessions.revokeFamily("bob", "phone");
        assertEquals(1, devices.countDocuments());
        sessions.deleteAllForUser("bob");
        assertEquals(0, devices.countDocuments());
    }

    @Test
    void providerInvalidationCannotEraseAReplacementAndUnsubscribeSuppressesQueuedPush() throws Exception {
        var device = new NativePushService.Device("fcm", token, "it");
        service.subscribe("bob", "phone", device);
        when(gateway.send("fcm", token, "it", Map.of("kind", "garden"))).thenAnswer(answer -> {
            service.subscribe("bob", "phone", device);
            return true;
        });
        service.deliver(devices.find().first(), "garden", null);
        assertEquals(1, devices.countDocuments());
        var queued = devices.find().first();
        service.unsubscribe("bob", "phone", new NativePushService.Device("fcm", null, null));
        service.deliver(queued, "garden", null);
        verify(gateway, times(1)).send(anyString(), anyString(), anyString(), anyMap());
        assertEquals(0, devices.countDocuments());
    }

    @Test
    void loginSkipsTheNewDeviceAndAnExpiredFamilyStopsDeliveryBeforeTtlCleanup() throws Exception {
        service.subscribe("bob", "phone", new NativePushService.Device("apns", token, "en"));
        service.subscribe("bob", "tablet", new NativePushService.Device("fcm", token, "it"));
        service.login(new WebPushService.SignIn("bob", "tablet"));
        verify(gateway, timeout(4000)).send("apns", token, "en", Map.of("kind", "login"));
        var queued = devices.find(eq("provider", "apns")).first();
        db.getCollection(CollectionNames.REFRESH_TOKENS).updateOne(eq("family_id", "phone"),
                new Document("$set", new Document("idle_until", 0L)));
        service.deliver(queued, "message", null);
        assertEquals(1, devices.countDocuments());
        assertEquals("tablet", devices.find().first().getString("family_id"));
        verify(gateway, times(1)).send(anyString(), anyString(), anyString(), anyMap());
    }

    @Test
    void aMutedConversationIsSilentAndAnUnmutedSenderIsNotNamedInThePayload() throws Exception {
        service.subscribe("bob", "phone", new NativePushService.Device("fcm", token, "it"));
        when(preferences.isMuted("bob", "muted")).thenReturn(true);
        service.message(new WebPushService.DirectMessage("bob", "muted"));
        verify(preferences, timeout(4000)).isMuted("bob", "muted");
        service.message(new WebPushService.DirectMessage("bob", "alice"));
        verify(gateway, timeout(4000)).send("fcm", token, "it", Map.of("kind", "message"));
        verify(gateway, times(1)).send(anyString(), anyString(), anyString(), anyMap());
    }

    @Test
    void alertsAndCallsUseSeparateAppleRegistrationsAndRespectTheServerDeadline() throws Exception {
        var events = new RealtimeNotifier(mock(SseSignalingHub.class), Optional.empty(), Optional.empty());
        events.setApplicationEventPublisher(event -> {
            if (event instanceof NativePushService.GardenAlert alert) service.garden(alert);
            if (event instanceof NativePushService.IncomingCall incoming) service.incoming(incoming);
            if (event instanceof NativePushService.DismissCall dismiss) service.dismiss(dismiss);
        });
        service.subscribe("bob", "phone", new NativePushService.Device("apns", token, "en"));
        String voip = "ef".repeat(32);
        service.subscribe("bob", "phone", new NativePushService.Device("voip", voip, "en"));
        events.garden("bob");
        verify(gateway, timeout(4000)).send("apns", token, "en", Map.of("kind", "garden"));
        String id = calls.tryCreate("alice", "bob", "video").orElseThrow();
        long deadline = calls.ringDeadline(calls.findById(id).orElseThrow());
        assertTrue(deadline > System.currentTimeMillis());
        events.ringing("bob", "alice", id);
        verify(gateway, timeout(4000)).send("voip", voip, "en",
                Map.of("kind", "call", "callId", id, "mode", "video", "expiresAt", Long.toString(deadline)));
        var lifecycle = new CallService(calls, null, null, null, null, events);
        assertTrue(lifecycle.answer(id, "bob", true));
        verify(gateway, timeout(4000)).send("apns", token, "en", Map.of("kind", "answered", "callId", id));
        service.deliver(devices.find(eq("provider", "voip")).first(), "call", id);
        verify(gateway, times(1)).send(org.mockito.ArgumentMatchers.eq("voip"), anyString(), anyString(), anyMap());
        assertTrue(lifecycle.end(id, "alice"));
        verify(gateway, timeout(4000)).send("apns", token, "en", Map.of("kind", "hangup", "callId", id));
        verify(gateway, times(4)).send(anyString(), anyString(), anyString(), anyMap());
    }
}
