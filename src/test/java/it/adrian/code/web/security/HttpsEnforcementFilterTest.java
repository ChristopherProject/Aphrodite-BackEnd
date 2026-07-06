package it.adrian.code.web.security;

import it.adrian.code.config.AphroditeProperties;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class HttpsEnforcementFilterTest {

    @Test
    void redirectsInsecureWhenTlsRequired() throws Exception {
        AphroditeProperties props = new AphroditeProperties();
        props.getSecurity().setRequireTls(true);
        HttpsEnforcementFilter filter = new HttpsEnforcementFilter(props);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/login");
        req.setScheme("http");
        req.setServerName("aphrodite.example");
        req.setServerPort(80);
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        assertEquals(308, res.getStatus());
        assertEquals("https://aphrodite.example/login", res.getHeader("Location"));
        verify(chain, never()).doFilter(req, res);
    }

    @Test
    void passesThroughWhenAlreadySecure() throws Exception {
        AphroditeProperties props = new AphroditeProperties();
        props.getSecurity().setRequireTls(true);
        HttpsEnforcementFilter filter = new HttpsEnforcementFilter(props);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/chat");
        req.setSecure(true);
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        verify(chain).doFilter(req, res);
    }

    @Test
    void redirectsWhenForwardedProtoSpoofedFromUntrustedIp() throws Exception {
        AphroditeProperties props = new AphroditeProperties();
        props.getSecurity().setRequireTls(true);
        props.getSecurity().setTrustForwardedHeaders(true);
        props.getSecurity().setTrustedProxyCidrs("10.0.0.0/8");
        HttpsEnforcementFilter filter = new HttpsEnforcementFilter(props);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/login");
        req.setScheme("http");
        req.setSecure(false);
        req.setRemoteAddr("203.0.113.50");
        req.addHeader("X-Forwarded-Proto", "https");
        req.setServerName("aphrodite.example");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        assertEquals(308, res.getStatus());
        verify(chain, never()).doFilter(req, res);
    }

    @Test
    void disabledWhenRequireTlsFalse() throws Exception {
        AphroditeProperties props = new AphroditeProperties();
        props.getSecurity().setRequireTls(false);
        HttpsEnforcementFilter filter = new HttpsEnforcementFilter(props);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/login");
        req.setScheme("http");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);

        verify(chain).doFilter(req, res);
    }
}
