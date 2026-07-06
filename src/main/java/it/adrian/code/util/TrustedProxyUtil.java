package it.adrian.code.util;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Restricts which remote addresses may set {@code X-Forwarded-*} headers.
 * Prevents TLS bypass when the app port is reachable directly from the internet.
 */
public final class TrustedProxyUtil {

    private TrustedProxyUtil() {}

    /***
     * @param remoteAddr {@link jakarta.servlet.ServletRequest#getRemoteAddr()}
     * @param configured comma-separated IPs or CIDRs (empty = loopback only)
     */
    public static boolean isTrustedProxy(String remoteAddr, String configured) {
        if (remoteAddr == null || remoteAddr.isBlank()) return false;
        Set<String> rules = parseRules(configured);
        if (rules.isEmpty()) {
            return isLoopback(remoteAddr);
        }
        byte[] remoteBytes = parseAddress(remoteAddr);
        if (remoteBytes == null) return false;
        for (String rule : rules) {
            if (matchesRule(remoteBytes, rule)) return true;
        }
        return false;
    }

    private static Set<String> parseRules(String configured) {
        if (configured == null || configured.isBlank()) return Set.of();
        return Arrays.stream(configured.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }

    private static boolean isLoopback(String remoteAddr) {
        return "127.0.0.1".equals(remoteAddr)
                || "0:0:0:0:0:0:0:1".equals(remoteAddr)
                || "::1".equals(remoteAddr);
    }

    private static byte[] parseAddress(String host) {
        try {
            return InetAddress.getByName(host).getAddress();
        } catch (UnknownHostException e) {
            return null;
        }
    }

    private static boolean matchesRule(byte[] address, String rule) {
        if (!rule.contains("/")) {
            byte[] exact = parseAddress(rule);
            return exact != null && Arrays.equals(address, exact);
        }
        String[] parts = rule.split("/", 2);
        byte[] network = parseAddress(parts[0]);
        if (network == null) return false;
        int prefix;
        try {
            prefix = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return false;
        }
        if (address.length != network.length || prefix < 0 || prefix > address.length * 8) {
            return false;
        }
        int fullBytes = prefix / 8;
        int remainder = prefix % 8;
        for (int i = 0; i < fullBytes; i++) {
            if (address[i] != network[i]) return false;
        }
        if (remainder == 0) return true;
        int mask = 0xFF << (8 - remainder);
        return (address[fullBytes] & mask) == (network[fullBytes] & mask);
    }

    /** Normalise Host header value to hostname without port. */
    public static String normaliseHost(String hostHeader) {
        if (hostHeader == null) return "";
        String host = hostHeader.trim().toLowerCase(Locale.ROOT);
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            return end > 0 ? host.substring(1, end) : host;
        }
        int colon = host.indexOf(':');
        return colon > 0 ? host.substring(0, colon) : host;
    }
}
