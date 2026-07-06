package it.adrian.code.web.security;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.util.OriginGuard;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Rejects cross-origin state-changing requests to {@code /web/*} when the
 * browser sends cookies. Complements SameSite=Strict with Origin/Referer checks.
 */
@Component
@Order(2)
@RequiredArgsConstructor
public class CookieCsrfFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    /** Cookie-authenticated web routes that must accept cross-site POST (none). */
    private static final Set<String> EXEMPT_PATHS = Set.of(
            "/web/login", "/web/login/2fa",
            "/web/register/start", "/web/register/confirm",
            "/web/auth/refresh", "/web/logout"
    );

    private final AphroditeProperties props;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        if (SAFE_METHODS.contains(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        String path = request.getServletPath();
        if (!path.startsWith("/web/") || EXEMPT_PATHS.contains(path)) {
            chain.doFilter(request, response);
            return;
        }

        if (!hasSessionCookie(request)) {
            chain.doFilter(request, response);
            return;
        }

        if (!OriginGuard.isSameSiteRequest(request, props.getSignaling().getAllowedOrigins())) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "cross-origin request denied");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean hasSessionCookie(HttpServletRequest request) {
        if (request.getCookies() == null) return false;
        for (var c : request.getCookies()) {
            if (JwtAuthenticationFilter.SESSION_COOKIE_NAME.equals(c.getName())
                    && c.getValue() != null && !c.getValue().isBlank()) {
                return true;
            }
        }
        return false;
    }
}
