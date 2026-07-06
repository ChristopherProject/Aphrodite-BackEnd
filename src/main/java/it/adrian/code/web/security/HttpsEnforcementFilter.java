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

/**
 * Redirects plain-HTTP requests to HTTPS when {@code require-tls} is enabled.
 * Works behind reverse proxies when {@code trust-forwarded-headers} is true.
 * Does not modify auth, ratchet, or business logic.
 */
@Component
@Order(-1)
@RequiredArgsConstructor
public class HttpsEnforcementFilter extends OncePerRequestFilter {

    private final AphroditeProperties props;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        if (!props.getSecurity().isRequireTls()) {
            chain.doFilter(request, response);
            return;
        }

        if (RequestSecurityUtil.isSecureRequest(request,
                props.getSecurity().isTrustForwardedHeaders(),
                props.getSecurity().getTrustedProxyCidrs())) {
            chain.doFilter(request, response);
            return;
        }

        response.setStatus(308);
        response.setHeader("Location", RequestSecurityUtil.buildHttpsRedirectUrl(request));
    }
}
