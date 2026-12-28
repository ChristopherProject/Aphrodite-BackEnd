package it.adrian.code.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayOutputStream;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Synthetic keys and in-memory HTTP responses only. */
class NativePushGatewayTest {
    private final ObjectMapper json = new ObjectMapper();
    private final MockEnvironment env = new MockEnvironment();
    private final HttpClient http = mock(HttpClient.class);
    private final List<HttpRequest> requests = new ArrayList<>();
    private final String token = "ab".repeat(32);
    private final Map<String, String> invite = Map.of("kind", "call", "callId", "5678900", "mode", "video",
            "expiresAt", Long.toString(System.currentTimeMillis() + 60_000));

    @Test
    void optionalByDefaultAndRejectsBrokenConfiguration() {
        var gateway = new NativePushGateway(json, env, http);
        assertFalse(gateway.capabilities().containsValue(true));
        assertThrows(IllegalStateException.class, () -> new NativePushGateway(json,
                new MockEnvironment().withProperty("APHRODITE_APNS_TEAM", "ABCDEF1234"), http));
        assertThrows(IllegalStateException.class, () -> new NativePushGateway(json,
                new MockEnvironment().withProperty("APHRODITE_FCM_ACCOUNT_B64", "invalid"), http));
        assertFalse(NativePushGateway.validToken("apns", token + "/"));
        assertFalse(NativePushGateway.validToken("voip", token + "a"));
        assertFalse(NativePushGateway.validToken("fcm", "https://example.org/" + token));
        assertTrue(NativePushGateway.validToken("fcm", "prefix:" + token));
        verifyNoInteractions(http);
    }

    @Test
    void onlyRingingInvitesUsePushKitAndAllRequestsReuseProviderAuthentication() throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var pair = generator.generateKeyPair();
        env.withProperty("APHRODITE_APNS_TEAM", "TEAM123456").withProperty("APHRODITE_APNS_KEY_ID", "TEST123456")
                .withProperty("APHRODITE_APNS_SANDBOX", "true")
                .withProperty("APHRODITE_APNS_KEY_B64", encoded(pem(pair.getPrivate().getEncoded())));
        respond(response(200, ""), response(200, ""), response(410, ""));
        var gateway = new NativePushGateway(json, env, http);
        assertFalse(gateway.send("voip", token, "it", Map.of("kind", "message")));
        assertFalse(gateway.send("apns", token, "it", invite));
        assertFalse(gateway.send("voip", token, "it", Map.of("kind", "call", "expiresAt", "0")));
        assertTrue(requests.isEmpty());
        assertFalse(gateway.send("voip", token, "it", invite));
        assertFalse(gateway.send("apns", token, "it", Map.of("kind", "hangup", "callId", "5678900")));
        assertTrue(gateway.send("apns", token, "en", Map.of("kind", "garden")));
        assertEquals(3, requests.size());
        var first = requests.get(0);
        assertEquals("https://api.sandbox.push.apple.com/3/device/" + token, first.uri().toString());
        assertEquals("voip", header(first, "apns-push-type"));
        assertEquals("it.adrian.aphrodite.voip", header(first, "apns-topic"));
        assertEquals("0", header(first, "apns-expiration"));
        var payload = json.readTree(body(first));
        assertEquals("5678900", payload.path("callId").asText());
        assertEquals(5, payload.size());
        String auth = header(first, "authorization");
        var jwt = JWT.require(Algorithm.ECDSA256((ECPublicKey) pair.getPublic(), null))
                .withIssuer("TEAM123456").build().verify(auth.substring(7));
        assertEquals("TEST123456", jwt.getKeyId());
        var second = requests.get(1);
        assertEquals(auth, header(second, "authorization"));
        assertEquals("background", header(second, "apns-push-type"));
        assertEquals("5", header(second, "apns-priority"));
        assertEquals("it.adrian.aphrodite", header(second, "apns-topic"));
        var last = requests.get(2);
        assertEquals("alert", header(last, "apns-push-type"));
        assertEquals("New activity in Aphrodite", json.readTree(body(last)).at("/aps/alert/body").asText());
    }

    @Test
    void fcmUsesShortLivedScopedAuthorizationAndOnlyDropsUnregisteredDevices() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        env.withProperty("APHRODITE_FCM_ACCOUNT_B64", encoded(json.writeValueAsString(Map.of("type", "service_account",
                "project_id", "garden-demo", "private_key", pem(pair.getPrivate().getEncoded()),
                "client_email", "push@garden-demo.iam.gserviceaccount.com"))));
        respond(response(200, "{\"access_token\":\"test-only\",\"expires_in\":3600}"), response(200, "{}"),
                response(404, "{}"), response(404, "{\"error\":{\"details\":[{\"errorCode\":\"UNREGISTERED\"}]}}"));
        var gateway = new NativePushGateway(json, env, http);
        assertFalse(gateway.send("fcm", token, "it", invite));
        assertFalse(gateway.send("fcm", token, "it", Map.of("kind", "message")));
        assertTrue(gateway.send("fcm", token, "it", Map.of("kind", "garden")));
        assertEquals(4, requests.size());
        var oauth = requests.get(0);
        assertEquals("https://oauth2.googleapis.com/token", oauth.uri().toString());
        String jwt = URLDecoder.decode(body(oauth).split("&assertion=")[1], UTF_8);
        JWT.require(Algorithm.RSA256((RSAPublicKey) pair.getPublic(), null))
                .withAudience(oauth.uri().toString()).withClaim("scope", "https://www.googleapis.com/auth/firebase.messaging")
                .build().verify(jwt);
        var first = requests.get(1);
        assertEquals("https://fcm.googleapis.com/v1/projects/garden-demo/messages:send", first.uri().toString());
        assertEquals("Bearer test-only", header(first, "authorization"));
        var message = json.readTree(body(first)).path("message");
        assertEquals(json.valueToTree(invite), message.path("data"));
        assertFalse(message.has("notification"));
        assertEquals("HIGH", message.at("/android/priority").asText());
        assertEquals("0s", message.at("/android/ttl").asText());
        assertEquals("3600s", json.readTree(body(requests.get(2))).at("/message/android/ttl").asText());
    }

    private static String encoded(String value) { return Base64.getEncoder().encodeToString(value.getBytes(UTF_8)); }
    private static String pem(byte[] bytes) {
        return "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder().encodeToString(bytes) + "\n-----END PRIVATE KEY-----";
    }
    private static String header(HttpRequest request, String name) {
        return request.headers().firstValue(name).orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(int status, String value) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(value);
        return response;
    }

    @SafeVarargs
    private final void respond(HttpResponse<String>... replies) throws Exception {
        when(http.send(any(HttpRequest.class), any())).thenAnswer(invocation -> {
            requests.add(invocation.getArgument(0));
            return replies[requests.size() - 1];
        });
    }

    private static String body(HttpRequest request) throws Exception {
        var result = new CompletableFuture<String>();
        var bytes = new ByteArrayOutputStream();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer part) {
                var chunk = new byte[part.remaining()];
                part.get(chunk);
                bytes.writeBytes(chunk);
            }
            public void onError(Throwable error) { result.completeExceptionally(error); }
            public void onComplete() { result.complete(bytes.toString(UTF_8)); }
        });
        return result.get(2, TimeUnit.SECONDS);
    }
}
