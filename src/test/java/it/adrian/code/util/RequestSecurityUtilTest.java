package it.adrian.code.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestSecurityUtilTest {

    @Test
    void detectsDirectHttps() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setSecure(true);
        assertTrue(RequestSecurityUtil.isSecureRequest(req, true));
    }

    @Test
    void detectsForwardedHttps() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setSecure(false);
        req.addHeader("X-Forwarded-Proto", "https");
        assertTrue(RequestSecurityUtil.isSecureRequest(req, true));
    }

    @Test
    void ignoresForwardedWhenTrustDisabled() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Forwarded-Proto", "https");
        assertFalse(RequestSecurityUtil.isSecureRequest(req, false));
    }

    @Test
    void buildsRedirectUrlWithQuery() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/chat");
        req.setServerName("aphrodite.example");
        req.setServerPort(443);
        req.setQueryString("lang=it");

        assertEquals("https://aphrodite.example/chat?lang=it",
                RequestSecurityUtil.buildHttpsRedirectUrl(req));
    }
}
