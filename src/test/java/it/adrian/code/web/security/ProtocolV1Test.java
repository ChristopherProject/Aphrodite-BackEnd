package it.adrian.code.web.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.CallRepository;
import it.adrian.code.repository.WsSecretReplayRepository;
import it.adrian.code.service.ChainKeyRatchetService;
import it.adrian.code.service.CryptoService;
import it.adrian.code.service.MessageCryptoService;
import it.adrian.code.service.RateLimiter;
import it.adrian.code.service.SecretChatService;
import it.adrian.code.service.SignalingSecurityService;
import it.adrian.code.service.chain.ChainKeyCrypto;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProtocolV1Test {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode fixture(String name) throws IOException {
        var file = Path.of("docs/protocols/v1/vectors", name + ".json").toFile();
        var data = JSON.readTree(file);
        assertEquals(1, data.required("version").intValue());
        return data;
    }

    @Test
    void bothSequencesMatchTheSharedClientTranscript() throws IOException {
        // Check the relay's actual JSON handling without a live clock or session repository.
        var ratchet = mock(ChainKeyRatchetService.class);
        var limiter = mock(RateLimiter.class);
        when(limiter.tryAcquireOrSuspend(anyString(), anyInt(), anyLong(), anyLong())).thenReturn(true);
        var relay = new SignalingSecurityService(ratchet, limiter, new AphroditeProperties(),
                mock(SecretChatService.class), mock(CallRepository.class), mock(WsSecretReplayRepository.class));
        var sessions = fixture("signing").required("sessions");
        assertEquals(2, sessions.size());
        for (var session : sessions) {
            var bootstrap = session.required("bootstrap");
            byte[] http = Base64.getDecoder().decode(bootstrap.required("chainKey").textValue());
            byte[] signal = ChainKeyCrypto.deriveWsBootstrap(http);
            int httpIndex = bootstrap.required("chainIndex").intValue();
            int signalIndex = 0;
            for (var step : session.required("steps")) {
                var auth = step.required("auth");
                assertEquals(bootstrap.required("chainKeyId"), auth.required("keyId"));
                String body = step.required("body").textValue();
                String nonce = auth.required("nonce").textValue();
                long timestamp = Long.parseLong(auth.required("timestamp").textValue());
                String index = auth.required("index").textValue();
                assertTrue(ChainKeyCrypto.isValidNonce(nonce));

                byte[] signature;
                switch (step.required("kind").textValue()) {
                    case "http" -> {
                        assertEquals(Integer.toString(httpIndex++), index);
                        URI url = URI.create(step.required("url").textValue());
                        var request = new MockHttpServletRequest();
                        request.setServletPath(url.getRawPath());
                        request.setQueryString(url.getRawQuery());
                        signature = ChainKeyCrypto.signRequest(ChainKeyCrypto.deriveMessageKey(http),
                                step.required("method").textValue().toUpperCase(Locale.ROOT),
                                ChainKeySignatureFilter.buildSigningPath(request), timestamp, nonce, body);
                        http = ChainKeyCrypto.deriveNextChainKey(http);
                    }
                    case "signal" -> {
                        assertEquals(Integer.toString(signalIndex++), index);
                        var signed = (ObjectNode) JSON.readTree(body);
                        signed.set("_auth", auth);
                        var frame = relay.verifyClientFrame("fixture", signed);
                        assertEquals(body, frame.toString());
                        String type = frame.required("type").textValue();
                        String to = frame.required("to").textValue();
                        verify(ratchet).verifyAndAdvanceWs(auth.required("keyId").textValue(),
                                "fixture", Integer.parseInt(index), timestamp, nonce,
                                auth.required("signature").textValue(), type, to, body);
                        signature = ChainKeyCrypto.signWsFrame(ChainKeyCrypto.deriveWsMessageKey(signal),
                                type, to, timestamp, nonce, frame.toString());
                        signal = ChainKeyCrypto.deriveNextWsChainKey(signal);
                    }
                    default -> throw new AssertionError("Unknown vector kind");
                }
                assertEquals(auth.required("signature").textValue(), ChainKeyCrypto.toHex(signature));
            }
            assertTrue(httpIndex > 0 && signalIndex > 0);
        }
    }

    @Test
    void restoreTheSameOpaqueBytesFromAnotherGzipWriterAndTheLegacyTransport() throws IOException {
        var cookie = fixture("cookie");
        String legacy = cookie.required("legacy").textValue();
        assertEquals(legacy, SessionCookieCodec.decode(cookie.required("compact").textValue()));
        assertEquals(legacy, SessionCookieCodec.decode(legacy));
        String encoded = SessionCookieCodec.encode(legacy);
        assertTrue(encoded.startsWith("gz1."));
        assertEquals(legacy, SessionCookieCodec.decode(encoded));
    }

    @Test
    void readOrdinaryMessageFromTheSharedStorageVector() throws IOException {
        var ordinary = fixture("chat").required("ordinary");
        var props = new AphroditeProperties();
        props.getJwt().setSecret(ordinary.required("label").textValue());
        var messages = new MessageCryptoService(new CryptoService(props));
        String text = ordinary.required("plaintext").textValue();
        assertEquals(text, messages.decrypt(ordinary.required("stored").textValue()));
        assertEquals(text, messages.decrypt(text));
        String stored = messages.encrypt(text);
        assertTrue(stored.startsWith("enc:"));
        assertEquals(text, messages.decrypt(stored));
    }
}
