package it.adrian.code.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Pure validation rules for production deployment. Extracted for unit tests
 * and startup checks without coupling to Spring lifecycle.
 */
public final class ProductionSecurityRules {

    private ProductionSecurityRules() {}

    public static boolean isProductionEnforced(AphroditeProperties props, String[] activeProfiles) {
        return props.getSecurity().isEnforceProduction()
                || Arrays.asList(activeProfiles).contains("prod");
    }

    /***
     * @return human-readable violations; empty when configuration is acceptable
     */
    public static List<String> validate(AphroditeProperties props, String[] activeProfiles) {
        List<String> violations = new ArrayList<>();
        if (!isProductionEnforced(props, activeProfiles)) {
            return violations;
        }

        String secret = props.getJwt().getSecret();
        if (secret == null || secret.isBlank()
                || SecurityStartupValidator.DEFAULT_JWT_SECRET.equals(secret)
                || secret.length() < SecurityStartupValidator.MIN_JWT_SECRET_LENGTH) {
            violations.add("APHRODITE_JWT_SECRET must be a random string of at least "
                    + SecurityStartupValidator.MIN_JWT_SECRET_LENGTH + " characters");
        }

        if (!props.getSecurity().isCookieSecure()) {
            violations.add("APHRODITE_COOKIE_SECURE must be true behind HTTPS");
        }

        if (!props.getSecurity().isRequireTls()) {
            violations.add("aphrodite.security.require-tls must be true in production");
        }

        String allowedHosts = props.getSecurity().getAllowedHosts();
        if (allowedHosts == null || allowedHosts.isBlank()) {
            violations.add("APHRODITE_ALLOWED_HOSTS must list every public hostname");
        }

        if (props.getSecurity().isTrustForwardedHeaders()
                && (props.getSecurity().getTrustedProxyCidrs() == null
                || props.getSecurity().getTrustedProxyCidrs().isBlank())) {
            violations.add("APHRODITE_TRUSTED_PROXY_CIDRS must be set when trusting forwarded headers");
        }

        String cors = props.getCorsAllowedOrigin();
        if (cors != null && "*".equals(cors.trim())) {
            violations.add("wildcard CORS is forbidden — set APHRODITE_CORS_ORIGINS explicitly");
        }

        String previous = props.getJwt().getPreviousSecret();
        if (previous != null && !previous.isBlank() && previous.equals(secret)) {
            violations.add("APHRODITE_JWT_SECRET_PREVIOUS must differ from APHRODITE_JWT_SECRET");
        }

        String mongoUri = props.getMongo().getUri();
        if (mongoUri != null && isOpenLocalMongo(mongoUri)) {
            violations.add("MONGO_URI must not use unauthenticated localhost in production");
        }

        return violations;
    }

    private static boolean isOpenLocalMongo(String uri) {
        String lower = uri.toLowerCase(Locale.ROOT);
        if (lower.contains("@")) return false;
        return lower.startsWith("mongodb://localhost")
                || lower.startsWith("mongodb://127.0.0.1")
                || lower.equals("mongodb://localhost:27017")
                || lower.equals("mongodb://127.0.0.1:27017");
    }
}
