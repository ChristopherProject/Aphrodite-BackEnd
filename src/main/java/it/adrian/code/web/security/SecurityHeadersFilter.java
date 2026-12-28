package it.adrian.code.web.security;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.util.RequestSecurityUtil;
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
import java.util.ArrayList;
import java.util.List;

/**
 * Adds baseline HTTP security headers on every response. CSP is tuned for the
 * JSP UI (self-hosted static assets, blob: media previews, optional CDN on
 * QR login page).
 */
@Component
@Order(0)
@RequiredArgsConstructor
public class SecurityHeadersFilter extends OncePerRequestFilter {

    private final AphroditeProperties props;
    private final it.adrian.code.signaling.LiveKitGateway liveKit;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        response.setHeader("Permissions-Policy",
                "camera=(self), microphone=(self), display-capture=(self), speaker-selection=(self), geolocation=(), payment=()");
        response.setHeader("Content-Security-Policy", buildCsp());
        response.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        response.setHeader("Cross-Origin-Resource-Policy", "same-origin");
        response.setHeader("X-Permitted-Cross-Domain-Policies", "none");
        if (props.getSecurity().isRequireTls()) {
            response.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        }
        if (RequestSecurityUtil.isSensitivePath(request.getServletPath())) {
            response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, private");
            response.setHeader("Pragma", "no-cache");
        }
        chain.doFilter(request, response);
    }

    private String buildCsp() {
        List<String> directives = new ArrayList<>();
        directives.add("default-src 'self'");
        directives.add("base-uri 'self'");
        directives.add("form-action 'self'");
        directives.add("frame-ancestors 'none'");
        directives.add("object-src 'none'");
        directives.add("script-src 'self' https://cdn.jsdelivr.net");
        directives.add("style-src 'self' 'unsafe-inline' https://fonts.googleapis.com");
        directives.add("img-src 'self' data: blob: https:");
        directives.add("media-src 'self' blob: https:");
        directives.add("connect-src 'self'" + liveKit.allowedOrigins());
        directives.add("font-src 'self' https://fonts.gstatic.com");
        if (props.getSecurity().isCookieSecure()) {
            directives.add("upgrade-insecure-requests");
        }
        return String.join("; ", directives);
    }
}
