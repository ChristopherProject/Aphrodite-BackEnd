package it.adrian.code.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureProbeUtilTest {

    @Test
    void blocksEnvAndGit() {
        assertTrue(InfrastructureProbeUtil.isBlockedProbe("/.env", "/.env"));
        assertTrue(InfrastructureProbeUtil.isBlockedProbe("/.git/config", "/.git/config"));
    }

    @Test
    void allowsLegitimateAdminRoute() {
        assertFalse(InfrastructureProbeUtil.isBlockedProbe("/admin", "/admin"));
        assertFalse(InfrastructureProbeUtil.isBlockedProbe("/chat", "/chat"));
    }

    @Test
    void blocksPathTraversal() {
        assertTrue(InfrastructureProbeUtil.isBlockedProbe("/chat/../admin", "/chat/../admin"));
    }
}
