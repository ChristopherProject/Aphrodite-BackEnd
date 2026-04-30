package it.adrian.code.service;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

@Service
public class PasswordService {

    private static final Pattern LEGACY_SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(12);

    public String hash(String plain) {
        return bcrypt.encode(plain);
    }

    public boolean verify(String plain, String storedHash) {
        if (plain == null || storedHash == null) return false;
        if (LEGACY_SHA256_HEX.matcher(storedHash).matches()) {
            return constantTimeEquals(legacySha256(plain), storedHash);
        }
        try {
            return bcrypt.matches(plain, storedHash);
        } catch (IllegalArgumentException invalidHash) {
            return false;
        }
    }

    public boolean isLegacyHash(String storedHash) {
        return storedHash != null && LEGACY_SHA256_HEX.matcher(storedHash).matches();
    }

    private static String legacySha256(String plain) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(plain.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashBytes.length * 2);
            for (byte b : hashBytes) {
                String h = Integer.toHexString(0xff & b);
                if (h.length() == 1) hex.append('0');
                hex.append(h);
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) return false;
        int diff = 0;
        for (int i = 0; i < a.length(); i++) diff |= a.charAt(i) ^ b.charAt(i);
        return diff == 0;
    }
}
