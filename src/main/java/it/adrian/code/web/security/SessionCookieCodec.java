package it.adrian.code.web.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Compact the already-issued envelope for browser transport. The REST wire
 * format, validation, expiry and legacy cookie values remain unchanged.
 */
public final class SessionCookieCodec {
    private static final String PREFIX = "gz1.";
    private static final int MAX_COOKIE_CHARS = 3800;
    private static final int MAX_ENVELOPE_BYTES = 16384;

    private SessionCookieCodec() {}

    public static String encode(String token) {
        if (token == null || token.isEmpty()) return "";
        byte[] envelope = Base64.getDecoder().decode(token);
        if (envelope.length > MAX_ENVELOPE_BYTES) throw new IllegalStateException("Session envelope too large");
        var buffer = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(buffer)) {
            gzip.write(envelope);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String cookie = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(buffer.toByteArray());
        if (cookie.length() > MAX_COOKIE_CHARS) throw new IllegalStateException("Session cookie too large");
        return cookie;
    }

    static String decode(String cookie) {
        if (cookie == null || !cookie.startsWith(PREFIX)) return cookie;
        if (cookie.length() > MAX_COOKIE_CHARS) return null;
        try {
            byte[] zipped = Base64.getUrlDecoder().decode(cookie.substring(PREFIX.length()));
            try (var gzip = new GZIPInputStream(new ByteArrayInputStream(zipped))) {
                byte[] envelope = gzip.readNBytes(MAX_ENVELOPE_BYTES + 1);
                if (envelope.length > MAX_ENVELOPE_BYTES) return null;
                return Base64.getEncoder().encodeToString(envelope);
            }
        } catch (IOException | IllegalArgumentException malformed) {
            return null;
        }
    }
}
