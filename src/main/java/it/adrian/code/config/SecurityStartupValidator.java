package it.adrian.code.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Fails fast when production security settings are unsafe (weak JWT secret,
 * cookies without Secure flag, wildcard CORS, TLS not required).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SecurityStartupValidator {

    /** Known weak default from {@code application.yml} — must never ship to prod. */
    public static final String DEFAULT_JWT_SECRET = "B374A26A71490437";
    public static final int MIN_JWT_SECRET_LENGTH = 32;

    private final AphroditeProperties props;
    private final Environment env;

    @EventListener(ApplicationReadyEvent.class)
    public void validateSecurityConfiguration() {
        List<String> violations = ProductionSecurityRules.validate(props, env.getActiveProfiles());
        if (!violations.isEmpty()) {
            throw new IllegalStateException("Production security: " + String.join("; ", violations));
        }
        if (ProductionSecurityRules.isProductionEnforced(props, env.getActiveProfiles())) {
            log.info("Production security checks passed (TLS required, secrets validated)");
        } else if (isWeakSecret(props.getJwt().getSecret())) {
            log.warn("Using default or weak JWT secret — set APHRODITE_JWT_SECRET before production "
                    + "(enable APHRODITE_ENFORCE_PRODUCTION_SECURITY=true or profile prod).");
        }
    }

    static boolean isWeakSecret(String secret) {
        return secret == null
                || secret.isBlank()
                || DEFAULT_JWT_SECRET.equals(secret)
                || secret.length() < MIN_JWT_SECRET_LENGTH;
    }
}
