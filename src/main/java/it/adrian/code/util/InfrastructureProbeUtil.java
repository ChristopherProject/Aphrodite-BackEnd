package it.adrian.code.util;

import java.util.Locale;
import java.util.Set;

/**
 * Blocks common infrastructure probe paths (scanners, CVE exploits) before they
 * reach application logic. Does not affect legitimate app routes.
 */
public final class InfrastructureProbeUtil {

    private static final Set<String> BLOCKED_EXACT = Set.of(
            "/.env", "/.git", "/.git/config", "/.svn", "/.htaccess",
            "/wp-login.php", "/wp-admin", "/phpmyadmin", "/pma",
            "/server-status", "/server-info", "/actuator", "/actuator/health",
            "/cgi-bin", "/vendor/phpunit", "/console", "/_all_dbs", "/config.json"
    );

    private static final String[] BLOCKED_PREFIXES = {
            "/wp-includes/", "/wp-content/plugins/", "/.git/",
            "/cgi-bin/", "/actuator/", "/../", "/..\\"
    };

    private InfrastructureProbeUtil() {}

    public static boolean isBlockedProbe(String servletPath, String uri) {
        if (servletPath == null) servletPath = "";
        if (uri == null) uri = "";
        String path = servletPath.toLowerCase(Locale.ROOT);
        String raw = uri.toLowerCase(Locale.ROOT);

        if (path.contains("..") || raw.contains("..")) return true;
        if (BLOCKED_EXACT.contains(path)) return true;

        for (String prefix : BLOCKED_PREFIXES) {
            if (path.startsWith(prefix)) return true;
        }
        return false;
    }
}
