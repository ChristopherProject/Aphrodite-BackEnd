package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.web.controller.web.WebIceController;
import it.adrian.code.web.exception.GlobalExceptionHandler;
import it.adrian.code.web.security.AuthenticatedUser;
import it.adrian.code.web.security.AuthenticatedUserArgumentResolver;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class IceServiceTest {
    private static final String STUN = "stun:stun.example.test:3478";
    private static final String TURN = "turn:relay.example.test:3478?transport=udp";
    private static final String TLS = "turns:relay.example.test:443?transport=tcp";
    private static final String TEST_SECRET = "synthetic-turn-test";

    @Test
    void browserReceivesOnlyItsIceConfigurationWithoutCaching() throws Exception {
        var service = new IceService(STUN, "", "", 3600, "all");
        var props = new AphroditeProperties();
        props.setUserAgent("Aphrodite");
        var users = org.mockito.Mockito.mock(it.adrian.code.repository.UserRepository.class);
        org.mockito.Mockito.when(users.getPrivacy("42")).thenReturn(new org.bson.Document());
        var mvc = MockMvcBuilders.standaloneSetup(new WebIceController(service, users))
                .setCustomArgumentResolvers(new AuthenticatedUserArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(props))
                .build();
        mvc.perform(get("/web/call/ice")).andExpect(status().isUnauthorized());
        mvc.perform(get("/web/call/ice").requestAttr(AuthenticatedUserArgumentResolver.ATTRIBUTE,
                        new AuthenticatedUser("42", "test", "user")))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.iceTransportPolicy").value("all"))
                .andExpect(jsonPath("$.iceServers[0].urls[0]").value(STUN))
                .andExpect(jsonPath("$.iceServers[0].username").doesNotExist())
                .andExpect(jsonPath("$.iceServers[0].credential").doesNotExist());
    }

    @Test
    void personalRelayExcludesStunAndNeverFallsBackWhenUnavailable() {
        var service = new IceService(STUN, TURN, TEST_SECRET, 3600, "all");
        var options = service.configuration("test", 42, true);
        assertEquals("relay", options.iceTransportPolicy());
        assertEquals(1, options.iceServers().size());
        assertEquals(List.of(TURN), options.iceServers().get(0).urls());
        var unavailable = new IceService(STUN, "", "", 3600, "all");
        assertThrows(it.adrian.code.web.exception.ApiException.class, () -> unavailable.configuration("test", 42, true));
    }

    @Test
    void localNetworkNeedsNoExternalServers() {
        var service = new IceService("", "", "", 3600, "all");
        assertTrue(service.configuration("42", 0).iceServers().isEmpty());
    }

    @Test
    void temporaryTurnCredentialMatchesCoturnRestFormatAndExpiresPerUser() {
        var service = new IceService(STUN, TURN + ", " + TLS, TEST_SECRET, 3600, "all");
        var servers = service.configuration("42", 1700000000L).iceServers();
        assertEquals(2, servers.size());
        var relay = servers.get(1);
        assertEquals(List.of(TURN, TLS), relay.urls());
        assertEquals("1700003600:42", relay.username());
        assertEquals("iMiha2yE0bS/d0opKQ8EMPMDlnw=", relay.credential());
        assertNotEquals(relay.credential(), service.configuration("43", 1700000000L).iceServers().get(1).credential());
        assertNotEquals(relay.credential(), service.configuration("42", 1700000001L).iceServers().get(1).credential());
    }

    @Test
    void relayOnlyOmitsStunAndSupportsIpv6() {
        String url = "turn:[2001:db8::1]:3478";
        var service = new IceService(STUN, url, TEST_SECRET, 600, "relay");
        var config = service.configuration("42", 0);
        assertEquals("relay", config.iceTransportPolicy());
        assertEquals(1, config.iceServers().size());
        assertEquals(List.of(url), config.iceServers().get(0).urls());
    }

    @Test
    void rejectIncompleteRelaySettingsAndMalformedIceUrlsAtStartup() {
        assertThrows(IllegalArgumentException.class, () -> new IceService(STUN, "", "", 600, "relay"));
        assertThrows(IllegalArgumentException.class, () -> new IceService(STUN, "", "", 600, "unknown"));
        assertThrows(IllegalArgumentException.class, () -> new IceService("", TURN, "", 600, "all"));
        assertThrows(IllegalArgumentException.class, () -> new IceService("", "", TEST_SECRET, 600, "all"));
        assertThrows(IllegalArgumentException.class, () -> new IceService("", TURN, TEST_SECRET, 0, "all"));
        assertThrows(IllegalArgumentException.class, () -> new IceService("", TURN, TEST_SECRET, 86401, "all"));
        assertThrows(IllegalArgumentException.class, () -> new IceService(TURN, "", "", 600, "all"));
        for (String url : List.of("turn:", "http://host", "turn://host", "turn:host:0", "turn:host:65536",
                "turn:host/path", "turn:user@host", "turn:host?transport=other", "turn:host#fragment", TURN + ",")) {
            assertThrows(IllegalArgumentException.class, () -> new IceService("", url, TEST_SECRET, 600, "all"), url);
        }
    }
}
