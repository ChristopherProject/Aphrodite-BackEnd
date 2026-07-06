package it.adrian.code.web.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.service.ChainKeyRatchetService;
import it.adrian.code.service.RateLimiter;
import it.adrian.code.web.exception.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Verifies per-request HMAC signatures derived from a symmetric chain ratchet.
 * Runs after {@link JwtAuthenticationFilter} so the caller identity is already
 * established; rejects unsigned / invalid API requests when the feature is on.
 */
@Component
@Order(2)
@RequiredArgsConstructor
public class ChainKeySignatureFilter extends OncePerRequestFilter {

    public static final String HEADER_KEY_ID = "X-Chain-Key-Id";
    public static final String HEADER_INDEX = "X-Chain-Index";
    public static final String HEADER_TIMESTAMP = "X-Chain-Timestamp";
    public static final String HEADER_SIGNATURE = "X-Chain-Signature";
    public static final String HEADER_NONCE = "X-Chain-Nonce";

    private static final Set<String> EXCLUDED_PATHS = Set.of(
            "/api/auth/chain/bootstrap",
            "/api/auth/chain/invalidate",
            "/api/auth/chain/rotate"
    );

    private final ChainKeyRatchetService ratchet;
    private final RateLimiter rateLimiter;
    private final AphroditeProperties props;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!props.getChainRatchet().isEnabled()) return true;
        String path = request.getServletPath();
        if (!path.startsWith("/api/")) return true;
        if (JwtAuthenticationFilter.PUBLIC_API_PATHS.contains(path)) return true;
        if (EXCLUDED_PATHS.contains(path)) return true;
        return false;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        ContentCachingRequestWrapper wrapped = wrapRequest(request);
        try {
            verifyOrReject(wrapped);
            chain.doFilter(wrapped, response);
        } catch (ApiException ex) {
            writeError(response, ex);
        }
    }

    private void verifyOrReject(ContentCachingRequestWrapper request) {
        AuthenticatedUser caller = (AuthenticatedUser) request.getAttribute(
                AuthenticatedUserArgumentResolver.ATTRIBUTE);
        if (caller == null) {
            throw ApiException.unauthorized("missing authentication");
        }

        enforceRequestRateLimit(caller.userId());

        String keyId = request.getHeader(HEADER_KEY_ID);
        String indexHeader = request.getHeader(HEADER_INDEX);
        String timestampHeader = request.getHeader(HEADER_TIMESTAMP);
        String signature = request.getHeader(HEADER_SIGNATURE);
        String nonce = request.getHeader(HEADER_NONCE);

        if (isBlank(keyId) || isBlank(indexHeader) || isBlank(timestampHeader)
                || isBlank(signature) || isBlank(nonce)) {
            throw ApiException.unauthorized("missing chain authentication headers");
        }

        int index;
        long timestamp;
        try {
            index = Integer.parseInt(indexHeader);
            timestamp = Long.parseLong(timestampHeader);
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("invalid chain index or timestamp");
        }
        if (index < 0) {
            throw ApiException.unauthorized("invalid chain index");
        }

        String body;
        try {
            body = readBody(request);
        } catch (IOException e) {
            throw ApiException.badRequest("unable to read request body");
        }
        String signingPath = buildSigningPath(request);

        ratchet.verifyAndAdvance(
                keyId, caller.userId(), index, timestamp, nonce, signature,
                request.getMethod().toUpperCase(), signingPath, body);
    }

    private void enforceRequestRateLimit(String userId) {
        AphroditeProperties.ChainRatchet cfg = props.getChainRatchet();
        String rateKey = "chain-req:" + userId;
        long remaining = rateLimiter.suspensionRemainingMs(rateKey);
        if (remaining > 0) {
            throw new RateLimitedException(remaining);
        }
        if (!rateLimiter.tryAcquireOrSuspend(
                rateKey,
                cfg.getRateLimitMaxRequests(),
                cfg.getRateLimitWindowMs(),
                cfg.getRateLimitSuspensionMs())) {
            long suspendedFor = rateLimiter.suspensionRemainingMs(rateKey);
            throw new RateLimitedException(suspendedFor > 0 ? suspendedFor : cfg.getRateLimitSuspensionMs());
        }
    }

    private void writeError(HttpServletResponse response, ApiException ex) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", ex.getStatus().value() + " " + ex.getStatus().getReasonPhrase());
        body.put("message", ex.getMessage());
        response.setStatus(ex.getStatus().value());
        if (ex instanceof RateLimitedException limited) {
            long retryMs = limited.retryAfterMs();
            body.put("retryAfterMs", retryMs);
            response.setHeader("Retry-After", String.valueOf(Math.max(1, (retryMs + 999) / 1000)));
        }
        response.setHeader(HttpHeaders.USER_AGENT, props.getUserAgent());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), body);
    }

    /** Carries the remaining suspension time for 429 responses. */
    static final class RateLimitedException extends ApiException {
        private final long retryAfterMs;

        RateLimitedException(long retryAfterMs) {
            super(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,
                    "request rate exceeded — suspended for " + retryAfterMs + "ms");
            this.retryAfterMs = retryAfterMs;
        }

        long retryAfterMs() {
            return retryAfterMs;
        }
    }

    private static ContentCachingRequestWrapper wrapRequest(HttpServletRequest request) {
        if (request instanceof ContentCachingRequestWrapper wrapper) {
            return wrapper;
        }
        return new ContentCachingRequestWrapper(request);
    }

    private static String readBody(ContentCachingRequestWrapper request) throws IOException {
        byte[] buf = request.getContentAsByteArray();
        if (buf.length == 0) {
            request.getInputStream().readAllBytes();
            buf = request.getContentAsByteArray();
        }
        return new String(buf, StandardCharsets.UTF_8);
    }

    /** Path used in the signing string: servlet path plus query string when present. */
    static String buildSigningPath(HttpServletRequest request) {
        String path = request.getServletPath();
        String query = request.getQueryString();
        if (query != null && !query.isEmpty()) {
            return path + "?" + query;
        }
        return path;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
