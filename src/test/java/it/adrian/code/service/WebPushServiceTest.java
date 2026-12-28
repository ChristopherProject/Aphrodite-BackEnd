package it.adrian.code.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.zerodeplibs.webpush.PushSubscription;
import it.adrian.code.repository.DirectStateRepository;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebPushServiceTest {
    private static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/test-only";
    private final MongoDatabase db = mock(MongoDatabase.class);
    private final DirectStateRepository state = mock(DirectStateRepository.class);
    private final ObjectMapper json = new ObjectMapper();
    private WebPushService service;

    @AfterEach
    void shutdown() {
        if (service != null) service.close();
    }

    @Test
    void optionalByDefaultAndRequiresCompleteConfiguration() {
        service = new WebPushService(db, state, json, "", "", "");
        assertEquals("", service.publicKey());
        service.message(new WebPushService.DirectMessage("recipient", "author"));
        verifyNoInteractions(state);
        assertThrows(IllegalStateException.class, () ->
                new WebPushService(db, state, json, "mailto:admin@example.org", "", ""));
    }

    @Test
    void recognizesBrowserPushServices() {
        assertTrue(WebPushService.provider(ENDPOINT));
        assertTrue(WebPushService.provider("https://updates.push.services.mozilla.com/wpush/v2/example"));
        assertTrue(WebPushService.provider("https://web.push.apple.com/example"));
        assertFalse(WebPushService.provider(null));
        assertFalse(WebPushService.provider("https://example.org/news"));
        assertFalse(WebPushService.provider("http://fcm.googleapis.com/news"));
        assertFalse(WebPushService.provider("https://fcm.googleapis.com/"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void preparesEncryptedRequestsWithDifferentLifetimesWithoutSending() throws Exception {
        MongoCollection<Document> subscriptions = mock(MongoCollection.class);
        when(db.getCollection("browser_push")).thenReturn(subscriptions);
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        service = configured(generator);
        assertEquals(65, Base64.getUrlDecoder().decode(service.publicKey()).length);
        var receiver = configured(generator);
        var keys = new PushSubscription.Keys();
        try {
            keys.setP256dh(receiver.publicKey());
        } finally {
            receiver.close();
        }
        byte[] auth = new byte[16];
        new SecureRandom().nextBytes(auth);
        keys.setAuth(Base64.getUrlEncoder().withoutPadding().encodeToString(auth));
        var device = new PushSubscription();
        device.setEndpoint(ENDPOINT);
        device.setKeys(keys);
        byte[] payload = "{\"kind\":\"call\"}".getBytes(StandardCharsets.UTF_8);
        var call = service.request(device, payload, true);
        assertEquals(URI.create(ENDPOINT), call.uri());
        assertEquals("POST", call.method());
        assertEquals("aes128gcm", call.headers().firstValue("Content-Encoding").orElseThrow());
        assertTrue(call.headers().firstValue("Authorization").isPresent());
        assertEquals("25", call.headers().firstValue("TTL").orElseThrow());
        assertEquals("high", call.headers().firstValue("Urgency").orElseThrow());
        assertTrue(call.bodyPublisher().orElseThrow().contentLength() > payload.length);
        var message = service.request(device, "{}".getBytes(StandardCharsets.UTF_8), false);
        assertEquals("3600", message.headers().firstValue("TTL").orElseThrow());
    }

    private WebPushService configured(KeyPairGenerator generator) throws Exception {
        var pair = generator.generateKeyPair();
        var encoder = Base64.getEncoder();
        return new WebPushService(db, state, json, "mailto:admin@example.org",
                encoder.encodeToString(pair.getPublic().getEncoded()),
                encoder.encodeToString(pair.getPrivate().getEncoded()));
    }
}
