package it.adrian.code.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Optional provider clients. Neither provider receives the Aphrodite session or a message preview. */
@Component
@Slf4j
public class NativePushGateway {
    private static final String GOOGLE_TOKEN = "https://oauth2.googleapis.com/token";
    private static final String FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    private static final Duration TIMEOUT = Duration.ofSeconds(6);

    private final ObjectMapper json;
    private final HttpClient http;
    private final String team, keyId, topic, apns, email, project;
    private final Algorithm apple, google;
    private final Object appleLock = new Object();
    private final Object googleLock = new Object();
    private String appleBearer, googleBearer;
    private Instant appleRefresh = Instant.EPOCH, googleRefresh = Instant.EPOCH;

    @Autowired
    public NativePushGateway(ObjectMapper json, Environment env) {
        this(json, env, HttpClient.newBuilder().version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
    }

    NativePushGateway(ObjectMapper json, Environment env, HttpClient http) {
        this.json = json;
        this.http = http;
        team = env.getProperty("APHRODITE_APNS_TEAM", "");
        keyId = env.getProperty("APHRODITE_APNS_KEY_ID", "");
        topic = env.getProperty("APHRODITE_APNS_BUNDLE", "it.adrian.aphrodite");
        apns = env.getProperty("APHRODITE_APNS_SANDBOX", Boolean.class, false)
                ? "https://api.sandbox.push.apple.com" : "https://api.push.apple.com";
        String appleKey = env.getProperty("APHRODITE_APNS_KEY_B64", "");
        String serviceAccount = env.getProperty("APHRODITE_FCM_ACCOUNT_B64", "");
        try {
            if (appleKey.isBlank() && team.isBlank() && keyId.isBlank()) {
                apple = null;
            } else {
                if (!team.matches("[A-Z0-9]{10}") || !keyId.matches("[A-Z0-9]{10}")
                        || !topic.matches("[A-Za-z0-9.-]{3,200}")) throw new IllegalArgumentException();
                var key = (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(
                        pkcs8(new String(Base64.getDecoder().decode(appleKey), UTF_8)));
                if (key.getParams().getOrder().bitLength() != 256) throw new IllegalArgumentException();
                apple = Algorithm.ECDSA256(null, key);
            }
        } catch (Exception malformed) {
            throw new IllegalStateException("Check APHRODITE_APNS_* configuration");
        }
        try {
            if (serviceAccount.isBlank()) {
                google = null;
                project = email = "";
            } else {
                var account = json.readTree(Base64.getDecoder().decode(serviceAccount));
                project = account.path("project_id").asText();
                email = account.path("client_email").asText();
                if (!"service_account".equals(account.path("type").asText())
                        || !project.matches("[a-z][a-z0-9-]{4,28}[a-z0-9]")
                        || !email.endsWith(".gserviceaccount.com")) throw new IllegalArgumentException();
                var key = (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(
                        pkcs8(account.path("private_key").asText()));
                google = Algorithm.RSA256(null, key);
            }
        } catch (Exception malformed) {
            throw new IllegalStateException("Check APHRODITE_FCM_ACCOUNT_B64 configuration");
        }
    }

    private static PKCS8EncodedKeySpec pkcs8(String key) {
        String encoded = key.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "").replaceAll("\\s", "");
        return new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encoded));
    }

    public Map<String, Boolean> capabilities() {
        return Map.of("fcm", google != null, "apns", apple != null, "voip", apple != null);
    }

    // Reuse a provider token for 45 minutes on the pooled HTTP/2 connection.
    private String appleToken() {
        synchronized (appleLock) {
            Instant now = Instant.now();
            if (!now.isBefore(appleRefresh)) {
                appleBearer = JWT.create().withKeyId(keyId).withIssuer(team).withIssuedAt(now).sign(apple);
                appleRefresh = now.plusSeconds(2700);
            }
            return appleBearer;
        }
    }

    private String googleToken() throws IOException, InterruptedException {
        synchronized (googleLock) {
            Instant now = Instant.now();
            if (now.isBefore(googleRefresh)) return googleBearer;
            String assertion = JWT.create().withIssuer(email).withAudience(GOOGLE_TOKEN)
                    .withClaim("scope", FCM_SCOPE).withIssuedAt(now).withExpiresAt(now.plusSeconds(3600)).sign(google);
            String form = "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion="
                    + URLEncoder.encode(assertion, UTF_8);
            var request = HttpRequest.newBuilder(URI.create(GOOGLE_TOKEN)).timeout(TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IOException("FCM authorization unavailable");
            var result = json.readTree(response.body());
            String value = result.path("access_token").asText();
            int ttl = result.path("expires_in").asInt();
            if (value.isBlank() || ttl <= 60) throw new IOException("Missing FCM authorization");
            googleRefresh = now.plusSeconds(Math.min(3600, ttl) - 60L);
            googleBearer = value;
            return value;
        }
    }

    private HttpRequest.Builder request(String url, String bearer, Object body) throws IOException {
        return HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                .header("Content-Type", "application/json").header("Authorization", "Bearer " + bearer)
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
    }

    private static String body(String lang) {
        return switch (lang) {
            case "en" -> "New activity in Aphrodite";
            case "ru" -> "Новое уведомление в Aphrodite";
            default -> "Novità su Aphrodite";
        };
    }

    /** True only when the provider explicitly invalidates this registration. */
    boolean send(String provider, String token, String lang, Map<String, String> data)
            throws IOException, InterruptedException {
        String kind = data.get("kind");
        boolean invite = "call".equals(kind);
        boolean dismiss = "hangup".equals(kind) || "answered".equals(kind);
        boolean fcm = "fcm".equals(provider);
        if (!capabilities().getOrDefault(provider, false) || !validToken(provider, token)
                || (!fcm && invite != "voip".equals(provider))) return false;
        HttpRequest request;
        if (fcm) {
            var android = Map.of("priority", invite || dismiss ? "HIGH" : "NORMAL",
                    "ttl", invite ? "0s" : dismiss ? "60s" : "3600s");
            var message = Map.of("token", token, "data", data, "android", android);
            request = request("https://fcm.googleapis.com/v1/projects/" + project + "/messages:send",
                    googleToken(), Map.of("message", message)).build();
        } else {
            var payload = new HashMap<String, Object>(data);
            payload.put("aps", invite || dismiss ? Map.of("content-available", 1)
                    : Map.of("alert", Map.of("title", "Aphrodite", "body", body(lang)), "sound", "default"));
            request = request(apns + "/3/device/" + token, appleToken(), payload)
                    .header("apns-topic", invite ? topic + ".voip" : topic)
                    .header("apns-push-type", invite ? "voip" : dismiss ? "background" : "alert")
                    .header("apns-priority", dismiss ? "5" : "10")
                    .header("apns-expiration", invite || dismiss ? "0" : Long.toString(Instant.now().getEpochSecond() + 3600))
                    .build();
        }
        if (invite && Long.parseLong(data.get("expiresAt")) <= System.currentTimeMillis()) return false;
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        if (status >= 200 && status < 300) return false;
        if (!fcm && status == 410) return true;
        if (fcm && status == 404) {
            for (var detail : json.readTree(response.body()).path("error").path("details")) {
                if ("UNREGISTERED".equals(detail.path("errorCode").asText())) return true;
            }
        }
        log.warn("Native push provider {} returned HTTP {}", provider, status);
        return false;
    }

    static boolean validToken(String provider, String token) {
        if (provider == null || token == null) return false;
        return switch (provider) {
            case "fcm" -> token.matches("[a-zA-Z0-9_:=-]{32,2048}");
            case "apns", "voip" -> token.matches("(?:[a-fA-F0-9]{2}){16,256}");
            default -> false;
        };
    }
}
