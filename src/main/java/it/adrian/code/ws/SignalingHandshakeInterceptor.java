package it.adrian.code.ws;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.JwtService;
import it.adrian.code.web.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Authenticates the WebSocket signaling handshake using the same JWT cookie
 * that backs the JSP UI, and rejects cross-origin upgrades unless explicitly
 * allowed. Stores the authenticated user id in session attributes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SignalingHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_USER_ID = "userId";
    public static final String ATTR_USERNAME = "username";

    private final JwtService jwt;
    private final UserRepository users;
    private final AphroditeProperties props;

    /***
     * @return true to proceed with the handshake, false to reject (returns 401).
     */
    @Override
    public boolean beforeHandshake(@NonNull ServerHttpRequest request,
                                   @NonNull ServerHttpResponse response,
                                   @NonNull WebSocketHandler wsHandler,
                                   @NonNull Map<String, Object> attributes) {
        if (!(request instanceof ServletServerHttpRequest servletReq)) return false;
        HttpServletRequest http = servletReq.getServletRequest();
        if (!originAllowed(http)) {
            log.debug("signaling handshake: origin rejected");
            return false;
        }
        String token = JwtAuthenticationFilter.extractToken(http);
        if (token == null || token.isBlank()) {
            log.debug("signaling handshake: no token");
            return false;
        }
        Optional<JsonNode> payload = jwt.validate(token);
        if (payload.isEmpty()) return false;
        String username = payload.get().path("username").asText();
        Optional<Document> user = users.findByUsername(username);
        if (user.isEmpty()) return false;
        attributes.put(ATTR_USER_ID, user.get().getString("_id"));
        attributes.put(ATTR_USERNAME, username);
        return true;
    }

    @Override
    public void afterHandshake(@NonNull ServerHttpRequest request,
                               @NonNull ServerHttpResponse response,
                               @NonNull WebSocketHandler wsHandler,
                               Exception exception) {}

    private boolean originAllowed(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) {
            // Non-browser clients may omit Origin; require JWT anyway.
            return true;
        }
        Set<String> allowed = configuredOrigins();
        if (allowed.isEmpty()) {
            return origin.equalsIgnoreCase(sameOrigin(request));
        }
        return allowed.stream().anyMatch(o -> o.equalsIgnoreCase(origin));
    }

    private Set<String> configuredOrigins() {
        String raw = props.getSignaling().getAllowedOrigins();
        if (raw == null || raw.isBlank()) return Set.of();
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }

    private String sameOrigin(HttpServletRequest request) {
        String scheme = forwardedProto(request);
        String host = request.getHeader("Host");
        if (host == null || host.isBlank()) {
            host = URI.create(request.getRequestURL().toString()).getAuthority();
        }
        return scheme + "://" + host;
    }

    private static String forwardedProto(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-Proto");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim().toLowerCase(Locale.ROOT);
        }
        return request.isSecure() ? "https" : "http";
    }
}
