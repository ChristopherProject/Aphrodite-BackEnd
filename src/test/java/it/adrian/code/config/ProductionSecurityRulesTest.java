package it.adrian.code.config;

import it.adrian.code.config.AphroditeProperties.Jwt;
import it.adrian.code.config.AphroditeProperties.Security;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ProductionSecurityRulesTest {

    @Test
    void productionValidationRunsDuringContextInitialization() {
        var runner = new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .withUserConfiguration(SecurityStartupValidator.class);
        runner.withBean(AphroditeProperties.class, ProductionSecurityRulesTest::defaults)
                .run(context -> {
                    Throwable cause = context.getStartupFailure();
                    assertNotNull(cause);
                    while (cause.getCause() != null) cause = cause.getCause();
                    assertTrue(cause.getMessage().contains("Production security"));
                });
        runner.withBean(AphroditeProperties.class, ProductionSecurityRulesTest::strongProd)
                .run(context -> assertNull(context.getStartupFailure()));
    }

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
        props.getSecurity().setAllowedHosts("aphrodite.example");
        props.getSecurity().setTrustedProxyCidrs("10.0.0.0/8");

        List<String> violations = ProductionSecurityRules.validate(props, new String[]{"prod"});
        assertFalse(violations.isEmpty());
        assertTrue(violations.stream().anyMatch(v -> v.contains("require-tls")));
        assertTrue(violations.stream().anyMatch(v -> v.contains("JWT_SECRET")));
        assertTrue(violations.stream().anyMatch(v -> v.contains("COOKIE_SECURE")));
    }

    @Test
    void prodProfileRejectsOpenLocalMongo() {
        AphroditeProperties props = strongProd();
        props.getMongo().setUri("mongodb://localhost:27017");

        List<String> violations = ProductionSecurityRules.validate(props, new String[]{"prod"});
        assertTrue(violations.stream().anyMatch(v -> v.contains("MONGO_URI")));
    }

    @Test
    void prodProfileRequiresAllowedHosts() {
        AphroditeProperties props = strongProd();
        props.getSecurity().setAllowedHosts("");

        List<String> violations = ProductionSecurityRules.validate(props, new String[]{"prod"});
        assertTrue(violations.stream().anyMatch(v -> v.contains("ALLOWED_HOSTS")));
    }

    @Test
    void prodProfileAcceptsStrongConfiguration() {
        AphroditeProperties props = strongProd();
        assertTrue(ProductionSecurityRules.validate(props, new String[]{"prod"}).isEmpty());
    }

    @Test
    void rejectsPreviousSecretSameAsCurrent() {
        AphroditeProperties props = strongProd();
        String secret = props.getJwt().getSecret();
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
        props.setMongo(new AphroditeProperties.Mongo());
        return props;
    }

    private static AphroditeProperties strongProd() {
        AphroditeProperties props = defaults();
        props.getSecurity().setEnforceProduction(true);
        props.getSecurity().setCookieSecure(true);
        props.getSecurity().setRequireTls(true);
        props.getSecurity().setAllowedHosts("aphrodite.example");
        props.getSecurity().setTrustedProxyCidrs("10.0.0.0/8");
        props.getJwt().setSecret("a-very-long-production-secret-key-value");
        props.getMongo().setUri("mongodb://user:pass@mongo.internal:27017/aphrodite");
        return props;
    }
}
