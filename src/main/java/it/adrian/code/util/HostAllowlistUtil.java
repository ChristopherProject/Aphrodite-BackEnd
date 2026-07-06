package it.adrian.code.util;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Host header allowlist checks for production deployments.
 */
public final class HostAllowlistUtil {

    private HostAllowlistUtil() {}

    /***
     * @param hostHeader raw {@code Host} header
     * @param allowedHosts comma-separated hostnames; empty = allow all (dev)
     */
    public static boolean isAllowedHost(String hostHeader, String allowedHosts) {
        if (allowedHosts == null || allowedHosts.isBlank()) return true;
        String host = TrustedProxyUtil.normaliseHost(hostHeader);
        if (host.isEmpty()) return false;
        Set<String> allowed = Arrays.stream(allowedHosts.split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        return allowed.contains(host);
    }
}
