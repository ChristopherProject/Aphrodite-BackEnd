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
    private static final String HMAC_ALG = "HmacSHA256";
    private static final byte[] LABEL_MESSAGE = "message".getBytes(StandardCharsets.UTF_8);
    private static final byte[] LABEL_CHAIN = "chain".getBytes(StandardCharsets.UTF_8);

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
     * @param messageKey derived message key for this request
     * @param method     HTTP verb (uppercase)
     * @param path       request path (including query string when present)
     * @param timestamp  unix seconds sent in {@code X-Chain-Timestamp}
     * @param body       raw request body (empty string when absent)
     * @return HMAC-SHA256 signature bytes.
     */
    public static byte[] signRequest(byte[] messageKey, String method, String path,
                                     long timestamp, String body) {
        String payload = method + "\n" + path + "\n" + timestamp + "\n" + body;
        return hmac(messageKey, payload.getBytes(StandardCharsets.UTF_8));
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
