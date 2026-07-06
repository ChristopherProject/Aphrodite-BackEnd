package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-CBC sign/verify used for JWT envelope. Logic preserved verbatim from the
 * original Encryption class so existing tokens stay valid after the migration.
 */
@Service
@RequiredArgsConstructor
public class CryptoService {

    private static final int IV_SIZE = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AphroditeProperties props;

    public String sign(String input) {
        try {
            byte[] encrypted = encrypt(input, props.getJwt().getSecret());
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < encrypted.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(String.format("%02X", encrypted[i]));
            }
            sb.append(']');
            return Base64.getEncoder().encodeToString(sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Sign failed", e);
        }
    }

    public String read(String signed) {
        try {
            return readWithKey(signed, props.getJwt().getSecret());
        } catch (Exception primaryFailure) {
            String previous = props.getJwt().getPreviousSecret();
            if (previous != null && !previous.isBlank()
                    && !previous.equals(props.getJwt().getSecret())) {
                try {
                    return readWithKey(signed, previous);
                } catch (Exception ignored) {
                    // fall through to original error
                }
            }
            throw new IllegalStateException("Read failed", primaryFailure);
        }
    }

    private String readWithKey(String signed, String key) throws Exception {
        byte[] decoded = Base64.getDecoder().decode(signed.getBytes(StandardCharsets.UTF_8));
        String encryptedText = new String(decoded, StandardCharsets.UTF_8);
        String[] tokens = encryptedText.replace("[", "").replace("]", "").split(",");
        byte[] bytes = new byte[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            bytes[i] = (byte) Integer.parseInt(tokens[i].trim(), 16);
        }
        return decrypt(bytes, key);
    }

    private byte[] encrypt(String input, String key) throws Exception {
        byte[] iv = new byte[IV_SIZE];
        RANDOM.nextBytes(iv);
        SecretKeySpec keySpec = deriveKey(key);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, new IvParameterSpec(iv));
        byte[] encrypted = cipher.doFinal(input.getBytes(StandardCharsets.UTF_8));
        byte[] combined = new byte[IV_SIZE + encrypted.length];
        System.arraycopy(iv, 0, combined, 0, IV_SIZE);
        System.arraycopy(encrypted, 0, combined, IV_SIZE, encrypted.length);
        return Base64.getEncoder().encode(combined);
    }

    private String decrypt(byte[] base64, String key) throws Exception {
        byte[] fresh = Base64.getDecoder().decode(base64);
        byte[] iv = new byte[IV_SIZE];
        System.arraycopy(fresh, 0, iv, 0, IV_SIZE);
        byte[] encrypted = new byte[fresh.length - IV_SIZE];
        System.arraycopy(fresh, IV_SIZE, encrypted, 0, encrypted.length);
        SecretKeySpec keySpec = deriveKey(key);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, keySpec, new IvParameterSpec(iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }

    private SecretKeySpec deriveKey(String key) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hashed = digest.digest(key.getBytes(StandardCharsets.UTF_8));
        byte[] keyBytes = new byte[16];
        System.arraycopy(hashed, 0, keyBytes, 0, 16);
        return new SecretKeySpec(keyBytes, "AES");
    }
}
