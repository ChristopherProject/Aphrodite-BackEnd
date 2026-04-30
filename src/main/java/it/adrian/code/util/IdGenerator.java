package it.adrian.code.util;

import java.security.SecureRandom;

public final class IdGenerator {

    private static final SecureRandom RANDOM = new SecureRandom();

    private IdGenerator() {}

    public static String generateRandomId() {
        return Integer.toString(1_000_000 + RANDOM.nextInt(10_000_000));
    }

    public static String generateOtpCode() {
        return Integer.toString(1_000_000 + RANDOM.nextInt(9_000_000));
    }
}
