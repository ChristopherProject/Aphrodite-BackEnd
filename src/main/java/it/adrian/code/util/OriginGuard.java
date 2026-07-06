package it.adrian.code.util;

import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Validates that a browser-initiated request originates from an allowed site.
 * Used as CSRF defense-in-depth for cookie-authenticated {@code /web/*} traffic.
 */
public final class OriginGuard {

    private OriginGuard() {}

    /***
     * @param request incoming HTTP request
     * @param configuredOrigins comma-separated extra allowed origins (from
     *                          {@code aphrodite.signaling.allowed-origins});
     *                          empty means same-host only
     * @return true when Origin/Referer matches the request host or allowlist
     */
    public static boolean isSameSiteRequest(HttpServletRequest request, String configuredOrigins) {
        String expected = buildExpectedOrigin(request);
        if (expected == null) return false;

        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            return originMatches(origin.trim(), expected, configuredOrigins);
        }

        String referer = request.getHeader("Referer");
        if (referer != null && !referer.isBlank()) {
            try {
                URI uri = URI.create(referer.trim());
                if (uri.getScheme() == null || uri.getHost() == null) return false;
                int port = uri.getPort();
                String refOrigin = uri.getScheme().toLowerCase(Locale.ROOT) + "://"
                        + uri.getHost().toLowerCase(Locale.ROOT)
                        + (port > 0 ? ":" + port : "");
                return originMatches(refOrigin, expected, configuredOrigins);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return false;
    }

    private static String buildExpectedOrigin(HttpServletRequest request) {
        String host = request.getServerName();
        if (host == null || host.isBlank()) return null;
        String scheme = request.getScheme();
        if (scheme == null || scheme.isBlank()) scheme = "https";
        int port = request.getServerPort();
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        return scheme.toLowerCase(Locale.ROOT) + "://" + host.toLowerCase(Locale.ROOT)
                + (defaultPort ? "" : ":" + port);
    }

    private static boolean originMatches(String candidate, String expected, String configuredOrigins) {
        if (candidate.equalsIgnoreCase(expected)) return true;
        if (configuredOrigins == null || configuredOrigins.isBlank()) return false;
        Set<String> allowed = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        return allowed.contains(candidate);
    }
}
