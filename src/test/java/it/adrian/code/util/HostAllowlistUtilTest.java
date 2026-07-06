package it.adrian.code.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostAllowlistUtilTest {

    @Test
    void emptyAllowlistPermitsAll() {
        assertTrue(HostAllowlistUtil.isAllowedHost("anything.example", ""));
    }

    @Test
    void rejectsUnknownHost() {
        assertFalse(HostAllowlistUtil.isAllowedHost("evil.example", "aphrodite.example"));
    }

    @Test
    void acceptsListedHostWithPort() {
        assertTrue(HostAllowlistUtil.isAllowedHost("aphrodite.example:443", "aphrodite.example"));
    }
}
