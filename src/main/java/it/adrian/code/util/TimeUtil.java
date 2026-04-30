package it.adrian.code.util;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

public final class TimeUtil {

    private static final DateTimeFormatter HUMAN_READABLE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);

    private TimeUtil() {}

    public static long nowSeconds() {
        return Instant.now().getEpochSecond();
    }

    public static String nowFormatted() {
        return HUMAN_READABLE.format(Instant.now());
    }

    public static boolean isTokenWithinWindow(long now, long renewal, long expiration) {
        return now >= renewal && now <= expiration;
    }
}
