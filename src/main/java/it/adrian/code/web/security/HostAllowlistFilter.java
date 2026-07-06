package it.adrian.code.web.security;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.util.HostAllowlistUtil;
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
 * Rejects requests whose {@code Host} header is not in the configured
 * allowlist (production). Mitigates cache poisoning and password-reset hijacks.
 */
@Component
@Order(-3)
@RequiredArgsConstructor
public class HostAllowlistFilter extends OncePerRequestFilter {

    private final AphroditeProperties props;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        String allowed = props.getSecurity().getAllowedHosts();
        if (allowed == null || allowed.isBlank()) {
            chain.doFilter(request, response);
            return;
        }
        if (!HostAllowlistUtil.isAllowedHost(request.getHeader("Host"), allowed)) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "invalid host");
            return;
        }
        chain.doFilter(request, response);
    }
}
