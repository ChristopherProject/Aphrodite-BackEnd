package it.adrian.code.service.chain;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * HMAC-SHA256 primitives for symmetric key ratcheting. Each chain step derives
 * two independent outputs via domain-separated labels ({@code message} vs
 * {@code chain}) so the signing key and the next chain key cannot be swapped.
 */
public final class ChainKeyCrypto {

    public static final int CHAIN_KEY_BYTES = 32;
    public static final int NONCE_BYTES = 16;
    public static final int NONCE_HEX_LENGTH = NONCE_BYTES * 2;
    private static final String HMAC_ALG = "HmacSHA256";
    private static final byte[] LABEL_MESSAGE = "message".getBytes(StandardCharsets.UTF_8);
    private static final byte[] LABEL_CHAIN = "chain".getBytes(StandardCharsets.UTF_8);
    private static final byte[] LABEL_WS_BOOTSTRAP = "ws-bootstrap".getBytes(StandardCharsets.UTF_8);
    private static final byte[] LABEL_WS_MESSAGE = "ws-message".getBytes(StandardCharsets.UTF_8);
    private static final byte[] LABEL_WS_CHAIN = "ws-chain".getBytes(StandardCharsets.UTF_8);

    private static final SecureRandom RNG = new SecureRandom();

    private ChainKeyCrypto() {}

    /***
     * @return 32 cryptographically random bytes for {@code chain_key_0}.
     */
    public static byte[] randomChainKey() {
        byte[] key = new byte[CHAIN_KEY_BYTES];
        RNG.nextBytes(key);
        return key;
    }

    /***
     * @param chainKey current chain key at index {@code n}
     * @return {@code message_key_n} — single-use signing material.
     */
    public static byte[] deriveMessageKey(byte[] chainKey) {
        return hmac(chainKey, LABEL_MESSAGE);
    }

    /***
     * @param chainKey current chain key at index {@code n}
     * @return {@code chain_key_{n+1}} — next ratchet state.
     */
    public static byte[] deriveNextChainKey(byte[] chainKey) {
        return hmac(chainKey, LABEL_CHAIN);
    }

    /***
     * @param rootChainKey freshly minted HTTP {@code chain_key_0}
     * @return independent WebSocket ratchet seed (domain-separated).
     */
    public static byte[] deriveWsBootstrap(byte[] rootChainKey) {
        return hmac(rootChainKey, LABEL_WS_BOOTSTRAP);
    }

    /***
     * @param wsChainKey current WS chain key at index {@code n}
     * @return single-use signing material for one WS frame.
     */
    public static byte[] deriveWsMessageKey(byte[] wsChainKey) {
        return hmac(wsChainKey, LABEL_WS_MESSAGE);
    }

    /***
     * @param wsChainKey current WS chain key at index {@code n}
     * @return next WS ratchet state.
     */
    public static byte[] deriveNextWsChainKey(byte[] wsChainKey) {
        return hmac(wsChainKey, LABEL_WS_CHAIN);
    }

    /***
     * @return 16 random bytes encoded as 32-char hex for {@code X-Chain-Nonce}.
     */
    public static String randomNonceHex() {
        byte[] nonce = new byte[NONCE_BYTES];
        RNG.nextBytes(nonce);
        return HexFormat.of().formatHex(nonce);
    }

    /***
     * @param messageKey derived message key for this request
     * @param method     HTTP verb (uppercase)
     * @param path       request path (including query string when present)
     * @param timestamp  unix seconds sent in {@code X-Chain-Timestamp}
     * @param nonce      single-use random hex from {@code X-Chain-Nonce}
     * @param body       raw request body (empty string when absent)
     * @return HMAC-SHA256 signature bytes.
     */
    public static byte[] signRequest(byte[] messageKey, String method, String path,
                                     long timestamp, String nonce, String body) {
        String payload = method + "\n" + path + "\n" + timestamp + "\n" + nonce + "\n" + body;
        return hmac(messageKey, payload.getBytes(StandardCharsets.UTF_8));
    }

    /***
     * @param wsMessageKey derived WS message key for this frame
     * @param type         envelope {@code type} field
     * @param to           envelope {@code to} field
     * @param timestamp    unix seconds in {@code _auth.timestamp}
     * @param nonce        single-use hex in {@code _auth.nonce}
     * @param body         canonical JSON of the envelope without {@code _auth}
     * @return HMAC-SHA256 signature bytes.
     */
    public static byte[] signWsFrame(byte[] wsMessageKey, String type, String to,
                                     long timestamp, String nonce, String body) {
        String payload = "WS\n" + type + "\n" + to + "\n" + timestamp + "\n" + nonce + "\n" + body;
        return hmac(wsMessageKey, payload.getBytes(StandardCharsets.UTF_8));
    }

    /***
     * @param nonce hex string from {@code X-Chain-Nonce}
     * @return true when format is valid.
     */
    public static boolean isValidNonce(String nonce) {
        if (nonce == null || nonce.length() != NONCE_HEX_LENGTH) return false;
        try {
            HexFormat.of().parseHex(nonce);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /***
     * @param expected computed signature
     * @param presented  signature from the caller header
     * @return true when both buffers are equal (constant-time).
     */
    public static boolean constantTimeEquals(byte[] expected, byte[] presented) {
        return MessageDigest.isEqual(expected, presented);
    }

    /***
     * @param signature raw HMAC bytes
     * @return lowercase hex encoding for wire transport.
     */
    public static String toHex(byte[] signature) {
        return HexFormat.of().formatHex(signature);
    }

    /***
     * @param hex lowercase/uppercase hex string from {@code X-Chain-Signature}
     * @return decoded bytes, or null when malformed.
     */
    public static byte[] fromHex(String hex) {
        if (hex == null || hex.length() != 64) return null;
        try {
            return HexFormat.of().parseHex(hex);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(key, HMAC_ALG));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }
}
