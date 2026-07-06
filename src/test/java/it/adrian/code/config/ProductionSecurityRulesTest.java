package it.adrian.code.config;

import it.adrian.code.config.AphroditeProperties.Jwt;
import it.adrian.code.config.AphroditeProperties.Security;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductionSecurityRulesTest {

    @Test
    void devProfileAllowsWeakDefaults() {
        AphroditeProperties props = defaults();
        assertTrue(ProductionSecurityRules.validate(props, new String[]{}).isEmpty());
    }

    @Test
    void prodProfileRejectsWeakConfiguration() {
        AphroditeProperties props = defaults();
        props.getSecurity().setEnforceProduction(true);
        props.getSecurity().setRequireTls(false);

        List<String> violations = ProductionSecurityRules.validate(props, new String[]{"prod"});
        assertFalse(violations.isEmpty());
        assertTrue(violations.stream().anyMatch(v -> v.contains("require-tls")));
        assertTrue(violations.stream().anyMatch(v -> v.contains("JWT_SECRET")));
        assertTrue(violations.stream().anyMatch(v -> v.contains("COOKIE_SECURE")));
    }

    @Test
    void prodProfileAcceptsStrongConfiguration() {
        AphroditeProperties props = defaults();
        props.getSecurity().setEnforceProduction(true);
        props.getSecurity().setCookieSecure(true);
        props.getSecurity().setRequireTls(true);
        props.getJwt().setSecret("a-very-long-production-secret-key-value");

        assertTrue(ProductionSecurityRules.validate(props, new String[]{"prod"}).isEmpty());
    }

    @Test
    void rejectsPreviousSecretSameAsCurrent() {
        AphroditeProperties props = defaults();
        props.getSecurity().setEnforceProduction(true);
        props.getSecurity().setCookieSecure(true);
        props.getSecurity().setRequireTls(true);
        String secret = "a-very-long-production-secret-key-value";
        props.getJwt().setSecret(secret);
        props.getJwt().setPreviousSecret(secret);

        List<String> violations = ProductionSecurityRules.validate(props, new String[]{"prod"});
        assertEquals(1, violations.size());
        assertTrue(violations.get(0).contains("PREVIOUS"));
    }

    private static AphroditeProperties defaults() {
        AphroditeProperties props = new AphroditeProperties();
        props.setCorsAllowedOrigin("");
        props.setJwt(new Jwt());
        props.setSecurity(new Security());
        return props;
    }
}
