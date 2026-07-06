package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.config.ProductionSecurityRules;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only operational security posture for administrators. Does not rotate
 * secrets or revoke sessions — surfaces checklist and config state only.
 */
@Service
@RequiredArgsConstructor
public class OperationalSecurityService {

    private final AdminService admin;
    private final AphroditeProperties props;
    private final Environment env;

    /***
     * @param caller authenticated administrator
     * @return rotation/TLS posture (no secret values exposed)
     */
    public Map<String, Object> rotationStatus(AuthenticatedUser caller) {
        admin.requireAdmin(caller);

        Map<String, Object> out = new LinkedHashMap<>();
        boolean prod = ProductionSecurityRules.isProductionEnforced(props, env.getActiveProfiles());
        out.put("production_enforced", prod);

        String previous = props.getJwt().getPreviousSecret();
        boolean previousConfigured = previous != null && !previous.isBlank();
        out.put("jwt_previous_secret_configured", previousConfigured);
        out.put("jwt_grace_rotation_active", previousConfigured);

        out.put("require_tls", props.getSecurity().isRequireTls());
        out.put("cookie_secure", props.getSecurity().isCookieSecure());
        out.put("trust_forwarded_headers", props.getSecurity().isTrustForwardedHeaders());
        out.put("trusted_proxy_cidrs_configured",
                props.getSecurity().getTrustedProxyCidrs() != null
                        && !props.getSecurity().getTrustedProxyCidrs().isBlank());
        out.put("allowed_hosts_configured",
                props.getSecurity().getAllowedHosts() != null
                        && !props.getSecurity().getAllowedHosts().isBlank());
        out.put("chain_ratchet_enabled", props.getChainRatchet().isEnabled());
        out.put("chain_rotate_after_seconds", props.getChainRatchet().getRotateAfterSeconds());
        out.put("chain_rotate_after_requests", props.getChainRatchet().getRotateAfterRequests());
        out.put("jwt_access_ttl_seconds", props.getJwt().getExpirationSeconds());
        out.put("jwt_refresh_ttl_seconds", props.getJwt().getRefreshExpirationSeconds());

        List<String> violations = ProductionSecurityRules.validate(props, env.getActiveProfiles());
        out.put("production_violations", violations);
        out.put("production_ready", violations.isEmpty());

        out.put("rotation_checklist", buildChecklist(previousConfigured));
        return out;
    }

    private List<String> buildChecklist(boolean jwtGraceActive) {
        List<String> steps = new ArrayList<>();
        steps.add("1. Generate new APHRODITE_JWT_SECRET (≥32 random chars)");
        steps.add("2. Set APHRODITE_JWT_SECRET_PREVIOUS to the current secret");
        steps.add("3. Deploy with the new APHRODITE_JWT_SECRET — existing sessions stay valid");
        steps.add("4. Wait for refresh TTL (" + props.getJwt().getRefreshExpirationSeconds() / 86400 + "d max)");
        steps.add("5. Remove APHRODITE_JWT_SECRET_PREVIOUS and redeploy");
        steps.add("Chain keys rotate automatically on JWT refresh (rotate-after-seconds="
                + props.getChainRatchet().getRotateAfterSeconds() + ")");
        if (jwtGraceActive) {
            steps.add("STATUS: JWT grace rotation is ACTIVE (previous secret configured)");
        }
        return steps;
    }
}
