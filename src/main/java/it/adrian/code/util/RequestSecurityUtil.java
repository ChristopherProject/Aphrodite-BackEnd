package it.adrian.code.util;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Shared helpers for TLS detection behind reverse proxies. Does not alter
 * request handling beyond classification.
 */
public final class RequestSecurityUtil {

    private RequestSecurityUtil() {}

    /***
     * @param request incoming HTTP request
     * @param trustForwardedHeaders when true, honour {@code X-Forwarded-Proto}
     * @param trustedProxyCidrs comma-separated trusted proxy IPs/CIDRs
     * @return true when the client connection is considered HTTPS
     */
    public static boolean isSecureRequest(HttpServletRequest request,
                                          boolean trustForwardedHeaders,
                                          String trustedProxyCidrs) {
        if (request.isSecure()) return true;
        if (!trustForwardedHeaders) return false;
        if (!TrustedProxyUtil.isTrustedProxy(request.getRemoteAddr(), trustedProxyCidrs)) {
            return false;
        }
        String forwarded = request.getHeader("X-Forwarded-Proto");
        if (forwarded == null || forwarded.isBlank()) return false;
        return "https".equalsIgnoreCase(forwarded.split(",")[0].trim());
    }

    /** @deprecated use {@link #isSecureRequest(HttpServletRequest, boolean, String)} */
    public static boolean isSecureRequest(HttpServletRequest request, boolean trustForwardedHeaders) {
        return isSecureRequest(request, trustForwardedHeaders, "");
    }

    /***
     * @param request incoming HTTP request
     * @return HTTPS URL for redirect (host + optional non-443 port + URI + query)
     */
    public static String buildHttpsRedirectUrl(HttpServletRequest request) {
        String host = request.getServerName();
        int port = request.getServerPort();
        StringBuilder url = new StringBuilder("https://").append(host);
        if (port != 443 && port != 80 && port > 0) {
            url.append(':').append(port);
        }
        url.append(request.getRequestURI());
        String query = request.getQueryString();
        if (query != null && !query.isBlank()) {
            url.append('?').append(query);
        }
        return url.toString();
    }

    /** Paths that must never be cached by shared proxies or browser disk cache. */
    public static boolean isSensitivePath(String path) {
        if (path == null) return false;
        return path.startsWith("/api/")
                || path.startsWith("/web/auth/")
                || path.startsWith("/web/login")
                || path.startsWith("/web/logout")
                || path.startsWith("/web/register")
                || path.startsWith("/web/account/")
                || path.startsWith("/web/settings/")
                || path.equals("/settings")
                || path.startsWith("/web/secret-chat/")
                || path.startsWith("/web/signaling/")
                || path.equals("/web/events");
    }
}
