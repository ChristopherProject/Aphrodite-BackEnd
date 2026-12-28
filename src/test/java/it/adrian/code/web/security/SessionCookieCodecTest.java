package it.adrian.code.web.security;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.service.CryptoService;
import it.adrian.code.service.JwtService;
import jakarta.servlet.http.Cookie;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionCookieCodecTest {
    @Test
    void browserValueFitsAndRestoresTheExactEnvelopeForNormalValidation() {
        var props = new AphroditeProperties();
        props.getJwt().setSecret(UUID.randomUUID().toString());
        props.getJwt().setExpirationSeconds(900);
        var users = mock(UserRepository.class);
        var sessions = mock(RefreshTokenRepository.class);
        String family = UUID.randomUUID().toString();
        when(sessions.active("1234567", family)).thenReturn(true, false);
        var jwt = new JwtService(new CryptoService(props), users, sessions, props);
        String user = "synthetic-browser-user";
        String placeholder = "x".repeat(60);
        when(users.findById("1234567")).thenReturn(Optional.of(
                new Document("username", user).append("hash_password", placeholder)));
        String issued = jwt.issue(user, "1234567", placeholder, "user", family);
        assertTrue(issued.length() > 4096, "Exercise a large legacy envelope");
        String compact = SessionCookieCodec.encode(issued);
        assertTrue(compact.length() <= 3800);
        var request = new MockHttpServletRequest();
        request.setCookies(new Cookie(JwtAuthenticationFilter.SESSION_COOKIE_NAME, compact));
        String restored = JwtAuthenticationFilter.extractToken(request);
        assertTrue(issued.equals(restored));
        assertEquals(family, jwt.validate(restored).orElseThrow().path("sid").asText());
        assertTrue(jwt.validate(restored).isEmpty(), "Revocation must invalidate an unexpired access cookie");
        assertTrue(issued.equals(SessionCookieCodec.decode(issued)));
    }

    @Test
    void honorCookieDeletionAndDiscardMalformedTransport() {
        assertEquals("", SessionCookieCodec.encode(""));
        assertEquals("", SessionCookieCodec.encode(null));
        assertNull(SessionCookieCodec.decode("gz1.bad"));
        assertNull(SessionCookieCodec.decode("gz1." + "a".repeat(3800)));
    }
}
