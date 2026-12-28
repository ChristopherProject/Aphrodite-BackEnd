package it.adrian.code.web.security;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.service.JwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves the caller identity for both API and Web traffic. Looks up the JWT
 * either in the {@code Authorization: Bearer ...} header (used by /api/*
 * clients) or in the {@code aphrodite_session} HTTP-only cookie (used by the
 * JSP UI). On success it stores an {@link AuthenticatedUser} as a request
 * attribute so {@link AuthenticatedUserArgumentResolver} can inject it into
 * controllers. On failure it lets the request continue: protected controllers
 * fail naturally via the resolver and the global exception handler returns
 * 401, while web pages do their own redirect.
 */
@Component
@Order(1)
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String SESSION_COOKIE_NAME = "aphrodite_session";

    /** API routes that skip JWT — shared with {@link ChainKeySignatureFilter}. */
    public static final Set<String> PUBLIC_API_PATHS = Set.of(
            "/api/login", "/api/login/2fa", "/api/register", "/api/register/confirm",
            "/api/requestOTP", "/api/resetPassword",
            "/api/auth/refresh", "/api/auth/qr/start", "/api/auth/qr/status"
    );

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/", "/login", "/register", "/login/qr",
            "/beta", "/terms", "/privacy", "/rules", "/delete-account", "/web/beta",
            "/api/login", "/api/login/2fa", "/api/register", "/api/register/confirm",
            "/api/requestOTP", "/api/resetPassword",
            "/api/auth/refresh", "/api/auth/qr/start", "/api/auth/qr/status",
            "/web/login", "/web/login/2fa",
            "/web/register/start", "/web/register/confirm",
            "/web/auth/refresh", "/web/auth/qr/start", "/web/auth/qr/status",
            "/web/logout"
    );

    private static final Set<String> PUBLIC_PREFIXES = Set.of(
            "/static/", "/css/", "/js/", "/images/", "/favicon",
            "/web/i18n/"
    );

    private final JwtService jwtService;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        String token = extractToken(request);
        if (token != null && !token.isBlank()) {
            Optional<JsonNode> payload = jwtService.validate(token);
            if (payload.isPresent()) {
                String username = payload.get().path("username").asText();
                String role = payload.get().path("role").asText("user");
                AuthenticatedUser auth = new AuthenticatedUser(payload.get().path("user_id").asText(),
                        username, role, payload.get().path("sid").asText());
                request.setAttribute(AuthenticatedUserArgumentResolver.ATTRIBUTE, auth);
                if (request.getServletPath().startsWith("/api/") || "navigate".equals(request.getHeader("Sec-Fetch-Mode"))) {
                    jwtService.recordActivity(auth.userId(), auth.sessionId());
                }
            }
        }
        if (request.getAttribute(AuthenticatedUserArgumentResolver.ATTRIBUTE) == null
                && "navigate".equals(request.getHeader("Sec-Fetch-Mode"))
                && "GET".equals(request.getMethod())
                && request.getServletPath().matches("/(chat|garden|support|settings|feed|profile|groups|channels|enemies|admin)(/.*)?")) {
            response.sendRedirect("/login");
            return;
        }
        chain.doFilter(request, response);
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getServletPath();
        if (PUBLIC_PATHS.contains(path)) return true;
        for (String p : PUBLIC_PREFIXES) {
            if (path.startsWith(p)) return true;
        }
        return false;
    }

    /***
     *
     * @param request the incoming HTTP request
     * @return the token from Authorization Bearer header, falling back to the
     *         aphrodite_session HTTP-only cookie used by the JSP UI.
     */
    public static String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7);
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (SESSION_COOKIE_NAME.equals(c.getName())) {
                    return SessionCookieCodec.decode(c.getValue());
                }
            }
        }
        return null;
    }
}
