package it.adrian.code.service.chain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChainKeyCryptoTest {

    @Test
    void messageAndChainKeysDiffer() {
        byte[] root = ChainKeyCrypto.randomChainKey();
        byte[] message = ChainKeyCrypto.deriveMessageKey(root);
        byte[] next = ChainKeyCrypto.deriveNextChainKey(root);
        assertFalse(java.util.Arrays.equals(message, next));
    }

    @Test
    void signRequestIsDeterministic() {
        byte[] key = ChainKeyCrypto.randomChainKey();
        byte[] messageKey = ChainKeyCrypto.deriveMessageKey(key);
        byte[] a = ChainKeyCrypto.signRequest(messageKey, "POST", "/api/chat/send",
                1_700_000_000L, "abcd".repeat(8), "body");
        byte[] b = ChainKeyCrypto.signRequest(messageKey, "POST", "/api/chat/send",
                1_700_000_000L, "abcd".repeat(8), "body");
        assertTrue(ChainKeyCrypto.constantTimeEquals(a, b));
    }

    @Test
    void nonceValidation() {
        assertTrue(ChainKeyCrypto.isValidNonce("abcd".repeat(8)));
        assertFalse(ChainKeyCrypto.isValidNonce("short"));
        assertFalse(ChainKeyCrypto.isValidNonce(null));
    }

    @Test
    void wsBootstrapIsDomainSeparated() {
        byte[] root = ChainKeyCrypto.randomChainKey();
        byte[] ws = ChainKeyCrypto.deriveWsBootstrap(root);
        assertNotEquals(
                ChainKeyCrypto.toHex(ChainKeyCrypto.deriveMessageKey(root)),
                ChainKeyCrypto.toHex(ws));
    }
}
