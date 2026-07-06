package it.adrian.code.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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

        String cors = props.getCorsAllowedOrigin();
        if (cors != null && "*".equals(cors.trim())) {
            violations.add("wildcard CORS is forbidden — set APHRODITE_CORS_ORIGINS explicitly");
        }

        String previous = props.getJwt().getPreviousSecret();
        if (previous != null && !previous.isBlank() && previous.equals(secret)) {
            violations.add("APHRODITE_JWT_SECRET_PREVIOUS must differ from APHRODITE_JWT_SECRET");
        }

        return violations;
    }
}
