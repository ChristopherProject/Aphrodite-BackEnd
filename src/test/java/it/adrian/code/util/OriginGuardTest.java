package it.adrian.code.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OriginGuardTest {

    @Test
    void acceptsMatchingOrigin() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/web/chat/send");
        req.setScheme("https");
        req.setServerName("aphrodite.example");
        req.setServerPort(443);
        req.addHeader("Origin", "https://aphrodite.example");

        assertTrue(OriginGuard.isSameSiteRequest(req, ""));
    }

    @Test
    void rejectsCrossOriginWithoutAllowlist() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/web/chat/send");
        req.setScheme("https");
        req.setServerName("aphrodite.example");
        req.setServerPort(443);
        req.addHeader("Origin", "https://evil.example");

        assertFalse(OriginGuard.isSameSiteRequest(req, ""));
    }

    @Test
    void acceptsConfiguredAllowlistOrigin() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/web/chat/send");
        req.setScheme("https");
        req.setServerName("aphrodite.example");
        req.setServerPort(443);
        req.addHeader("Origin", "https://app.example.com");

        assertTrue(OriginGuard.isSameSiteRequest(req, "https://app.example.com"));
    }
}
