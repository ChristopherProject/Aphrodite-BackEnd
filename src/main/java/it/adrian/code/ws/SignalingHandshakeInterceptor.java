package it.adrian.code.ws;

import com.fasterxml.jackson.databind.JsonNode;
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

import java.util.Map;
import java.util.Optional;

/**
 * Authenticates the WebSocket signaling handshake using the same JWT cookie
 * that backs the JSP UI. Stores the authenticated user id in the WS session
 * attributes so the handler can stamp the {@code from} field server-side and
 * prevent peer-id spoofing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SignalingHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_USER_ID = "userId";
    public static final String ATTR_USERNAME = "username";

    private final JwtService jwt;
    private final UserRepository users;

    /***
     *
     * @param request the upgrade request
     * @param response the upgrade response
     * @param wsHandler the target handler
     * @param attributes WS session attributes (we put userId/username here)
     * @return true to proceed with the handshake, false to reject (returns 401).
     */
    @Override
    public boolean beforeHandshake(@NonNull ServerHttpRequest request,
                                   @NonNull ServerHttpResponse response,
                                   @NonNull WebSocketHandler wsHandler,
                                   @NonNull Map<String, Object> attributes) {
        if (!(request instanceof ServletServerHttpRequest servletReq)) return false;
        HttpServletRequest http = servletReq.getServletRequest();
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
}
