package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.util.TimeUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

/**
 * Custom JWT service. Wire format and validation logic preserved verbatim from
 * the original {@code Querys#authJWTLogin} / {@code validateJWT}: a Base64
 * envelope wrapping {@code accessToken} (an AES-CBC-signed session blob) and a
 * {@code signature} (the AES-CBC-signed delivery header). Kept intentionally
 * compatible with the existing envelope. Each login now also carries its server-side family ID.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JwtService {

    private final CryptoService crypto;
    private final UserRepository users;
    private final RefreshTokenRepository sessions;
    private final AphroditeProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    public void recordActivity(String owner, String family) {
        sessions.touch(owner, family);
    }

    /***
     *
     * @param username account username (already authenticated)
     * @param userId account unique id (used as token serial)
     * @param hashedPassword stored SHA-256 hash (embedded in the inner session
     *                      to bind the token to the password — rotating the
     *                      password invalidates outstanding tokens)
     * @param role account role (user / staff)
     * @return the encoded auth token to be returned to the caller.
     */
    public String issue(String username, String userId, String hashedPassword, String role, String family) {
        long renewal = TimeUtil.nowSeconds();
        long expiration = renewal + props.getJwt().getExpirationSeconds();
        String header = "{\"certificate\":\"Aphrodite\",\"type\":\"JWT\", \"version\": \"1.0\""
                + ",\"delivered\": " + renewal + "}";
        String data = mapper.createObjectNode().put("state", "success").put("username", username)
                .put("hash_password", hashedPassword).put("role", role).toString();
        String sessionInner = Base64.getEncoder().encodeToString(data.getBytes(StandardCharsets.UTF_8));
        String session = crypto.sign("{\"session\":\"" + sessionInner + "\","
                + "\"renewal\": " + renewal + ","
                + "\"serial\": " + userId + ","
                + "\"sid\":\"" + family + "\","
                + "\"expiration\": " + expiration + "}");
        String envelope = "{\"accessToken\": \""
                + Base64.getEncoder().encodeToString(session.getBytes(StandardCharsets.UTF_8))
                + "\", \"signature\": \"" + crypto.sign(header) + "\"}";
        return Base64.getEncoder().encodeToString(envelope.getBytes(StandardCharsets.UTF_8));
    }

    /***
     *
     * @param token the token returned by {@link #issue}
     * @return the inner session payload (with username, hash_password, role) if
     *         the token is structurally valid, the renewal/expiration window
     *         holds and the embedded password hash still matches a live user.
     *         Touches {@code last_seen} as a side effect when valid.
     */
    public Optional<JsonNode> validate(String token) {
        try {
            String envelopeJson = new String(Base64.getDecoder().decode(token), StandardCharsets.UTF_8);
            JsonNode envelope = mapper.readTree(envelopeJson);
            String signature = envelope.path("signature").asText(null);
            if (signature == null) return Optional.empty();
            JsonNode header = mapper.readTree(crypto.read(signature));
            long delivered = header.path("delivered").asLong();
            String accessToken = envelope.path("accessToken").asText();
            String sessionEncrypted = new String(Base64.getDecoder().decode(accessToken), StandardCharsets.UTF_8);
            JsonNode session = mapper.readTree(crypto.read(sessionEncrypted));
            if (!session.has("renewal") || !session.has("expiration") || !session.has("serial")) {
                return Optional.empty();
            }
            long renewal = session.path("renewal").asLong();
            long expiration = session.path("expiration").asLong();
            long now = TimeUtil.nowSeconds();
            if (now - delivered > expiration) return Optional.empty();
            if (!TimeUtil.isTokenWithinWindow(now, renewal, expiration)) return Optional.empty();
            String inner = session.path("session").asText();
            JsonNode payload = mapper.readTree(new String(Base64.getDecoder().decode(inner), StandardCharsets.UTF_8));
            // Bind the token to a *specific* account: look up by the serial
            // (userId) embedded in the envelope, then verify the password hash
            // still matches. With unsalted SHA-256 several users could share an
            // identical hash, so a hash-only lookup would happily resolve any
            // of them and rotating the password would not actually invalidate
            // outstanding tokens. Resolving by serial fixes both.
            String serial = session.path("serial").asText();
            if (serial.isEmpty()) return Optional.empty();
            Optional<Document> live = users.findById(serial);
            if (live.isEmpty() || live.get().getBoolean("banned", false) || live.get().containsKey("deleting")) {
                return Optional.empty();
            }
            String family = session.path("sid").asText(null);
            if (!sessions.active(serial, family)) return Optional.empty();
            if (!(payload instanceof com.fasterxml.jackson.databind.node.ObjectNode identity)) return Optional.empty();
            identity.put("sid", family).put("user_id", serial);
            String embeddedHash = payload.path("hash_password").asText();
            String storedHash = live.get().getString("hash_password");
            if (storedHash == null || embeddedHash.isEmpty() || !storedHash.equals(embeddedHash)) {
                return Optional.empty();
            }
            String username = live.get().getString("username");
            if (!username.equals(payload.path("username").asText())) return Optional.empty();
            users.touchLastSeen(username, now);
            return Optional.of(payload);
        } catch (Exception e) {
            log.debug("Token validation failed");
            return Optional.empty();
        }
    }

    /***
     * Lightweight parse of the user serial embedded in a freshly issued token.
     * Used to attach chain bootstrap material without a DB round-trip.
     *
     * @param token encoded auth token from {@link #issue}
     * @return user id (serial) when structurally parseable.
     */
    public Optional<String> extractSerial(String token) {
        try {
            String envelopeJson = new String(Base64.getDecoder().decode(token), StandardCharsets.UTF_8);
            JsonNode envelope = mapper.readTree(envelopeJson);
            String accessToken = envelope.path("accessToken").asText();
            String sessionEncrypted = new String(Base64.getDecoder().decode(accessToken), StandardCharsets.UTF_8);
            JsonNode session = mapper.readTree(crypto.read(sessionEncrypted));
            String serial = session.path("serial").asText();
            return serial.isEmpty() ? Optional.empty() : Optional.of(serial);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /***
     * Full validation (expiry, password binding) then returns the embedded user id.
     *
     * @param token encoded auth token
     * @return user id when the token is fully valid
     */
    public Optional<String> validateSerial(String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        if (validate(token).isEmpty()) return Optional.empty();
        return extractSerial(token);
    }
}
