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
     * @return true when the client connection is considered HTTPS
     */
    public static boolean isSecureRequest(HttpServletRequest request, boolean trustForwardedHeaders) {
        if (request.isSecure()) return true;
        if (!trustForwardedHeaders) return false;
        String forwarded = request.getHeader("X-Forwarded-Proto");
        if (forwarded == null || forwarded.isBlank()) return false;
        return "https".equalsIgnoreCase(forwarded.split(",")[0].trim());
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
}
