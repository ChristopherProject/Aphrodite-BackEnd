package it.adrian.code.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * Fails fast when production security settings are unsafe (weak JWT secret,
 * cookies without Secure flag, wildcard CORS).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SecurityStartupValidator {

    /** Known weak default from {@code application.yml} — must never ship to prod. */
    public static final String DEFAULT_JWT_SECRET = "B374A26A71490437";
    private static final int MIN_JWT_SECRET_LENGTH = 32;

    private final AphroditeProperties props;
    private final Environment env;

    @EventListener(ApplicationReadyEvent.class)
    public void validateSecurityConfiguration() {
        boolean enforce = props.getSecurity().isEnforceProduction()
                || Arrays.asList(env.getActiveProfiles()).contains("prod");

        String secret = props.getJwt().getSecret();
        boolean weakSecret = secret == null
                || secret.isBlank()
                || DEFAULT_JWT_SECRET.equals(secret)
                || secret.length() < MIN_JWT_SECRET_LENGTH;

        if (enforce) {
            if (weakSecret) {
                throw new IllegalStateException(
                        "Production security: set APHRODITE_JWT_SECRET to a random string "
                                + "of at least " + MIN_JWT_SECRET_LENGTH + " characters "
                                + "(default secret is forbidden).");
            }
            if (!props.getSecurity().isCookieSecure()) {
                throw new IllegalStateException(
                        "Production security: set APHRODITE_COOKIE_SECURE=true behind HTTPS.");
            }
            String cors = props.getCorsAllowedOrigin();
            if (cors != null && "*".equals(cors.trim())) {
                throw new IllegalStateException(
                        "Production security: wildcard CORS is forbidden. "
                                + "Set aphrodite.cors-allowed-origin to explicit origins.");
            }
            log.info("Production security checks passed");
        } else if (weakSecret) {
            log.warn("Using default or weak JWT secret — set APHRODITE_JWT_SECRET before production "
                    + "(enable APHRODITE_ENFORCE_PRODUCTION_SECURITY=true to fail startup).");
        }
    }
}
