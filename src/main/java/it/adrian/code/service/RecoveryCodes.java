package it.adrian.code.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

/** Independent random values displayed once. Store only owner-bound digests. */
final class RecoveryCodes {
    private static final SecureRandom RANDOM = new SecureRandom();

    private RecoveryCodes() {}

    static List<String> generate() {
        return IntStream.range(0, 8).mapToObj(index -> {
            byte[] raw = new byte[16];
            RANDOM.nextBytes(raw);
            String compact = HexFormat.of().withUpperCase().formatHex(raw);
            return String.join("-", compact.substring(0, 8), compact.substring(8, 16),
                    compact.substring(16, 24), compact.substring(24));
        }).toList();
    }

    static String digest(String owner, String value) {
        if (value == null || value.length() > 40) return null;
        String code = value.strip().replace("-", "").toUpperCase(Locale.ROOT);
        if (!code.matches("[A-F0-9]{32}")) return null;
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(hash.digest((owner + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
