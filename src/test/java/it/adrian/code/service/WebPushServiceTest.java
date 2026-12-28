package it.adrian.code.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import it.adrian.code.repository.DirectStateRepository;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static it.adrian.code.service.PushTestFixture.ENDPOINT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebPushServiceTest {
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
        service.requestReceived(new WebPushService.ContactRequest("recipient", "sender"));
        service.signedIn(new WebPushService.SignIn("recipient", "private"));
        verifyNoInteractions(state);
        assertThrows(IllegalStateException.class, () ->
                new WebPushService(db, state, json, "mailto:admin@example.org", "", ""));
    }

    @Test
    void contactRequestsRevealNoIdentityAndExistingDirectLinksKeepThePeer() {
        assertEquals(Map.of("kind", "garden", "lang", "it"),
                WebPushService.payload(WebPushService.Kind.GARDEN, "private", "it"));
        assertEquals(Map.of("kind", "login", "lang", "it"),
                WebPushService.payload(WebPushService.Kind.LOGIN, "private", "it"));
        assertEquals(Map.of("kind", "request", "lang", "it"),
                WebPushService.payload(WebPushService.Kind.REQUEST, "private", "it"));
        assertEquals(Map.of("kind", "message", "peer", "recipient", "lang", "en"),
                WebPushService.payload(WebPushService.Kind.MESSAGE, "recipient", "en"));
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
        var fixture = new PushTestFixture();
        service = fixture.service(db);
        assertEquals(65, Base64.getUrlDecoder().decode(service.publicKey()).length);
        var device = fixture.device;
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
}
