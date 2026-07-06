package it.adrian.code.util;

import it.adrian.code.web.exception.ApiException;

/**
 * Validates uploaded media bytes against declared Content-Type using magic
 * numbers. Prevents polyglot / executable uploads disguised as images or audio.
 */
public final class MediaMagicValidator {

    private MediaMagicValidator() {}

    /***
     * @param data raw upload bytes
     * @param contentType declared HTTP Content-Type
     * @throws ApiException 400 when bytes do not match the declared type
     */
    public static void assertMatches(byte[] data, String contentType) {
        if (data == null || data.length < 4) {
            throw ApiException.badRequest("empty or truncated upload");
        }
        String ct = contentType == null ? "" : contentType.toLowerCase().split(";")[0].trim();

        if (ct.startsWith("image/jpeg") || ct.equals("image/jpg")) {
            require(data, "JPEG", (byte) 0xFF, (byte) 0xD8, (byte) 0xFF);
        } else if (ct.equals("image/png")) {
            require(data, "PNG", (byte) 0x89, 0x50, 0x4E, 0x47);
        } else if (ct.equals("image/gif")) {
            require(data, "GIF", 0x47, 0x49, 0x46);
        } else if (ct.equals("image/webp")) {
            require(data, "RIFF", 0x52, 0x49, 0x46, 0x46);
            if (data.length < 12) throw ApiException.badRequest("truncated WebP upload");
            requireAt(data, 8, "WebP", 0x57, 0x45, 0x42, 0x50);
        } else if (ct.equals("video/mp4")) {
            assertMp4(data);
        } else if (ct.startsWith("audio/mpeg") || ct.equals("audio/mp3")) {
            assertMpegAudio(data);
        } else if (ct.startsWith("audio/mp4") || ct.equals("audio/x-m4a")) {
            assertMp4(data);
        } else if (ct.equals("audio/webm")) {
            require(data, "WebM", 0x1A, 0x45, (byte) 0xDF, (byte) 0xA3);
        } else if (ct.equals("audio/ogg") || ct.startsWith("audio/ogg")) {
            require(data, "OGG", 0x4F, 0x67, 0x67, 0x53);
        } else if (ct.startsWith("image/")) {
            throw ApiException.badRequest("unsupported image Content-Type");
        } else {
            throw ApiException.badRequest("unsupported media Content-Type for magic validation");
        }
    }

    private static void assertMp4(byte[] data) {
        if (data.length < 12) throw ApiException.badRequest("truncated MP4 upload");
        requireAt(data, 4, "MP4 ftyp", 0x66, 0x74, 0x79, 0x70);
    }

    private static void assertMpegAudio(byte[] data) {
        if (startsWith(data, 0x49, 0x44, 0x33)) return; // ID3
        if (data.length >= 2 && (data[0] & (byte) 0xFF) == (byte) 0xFF
                && ((data[1] & (byte) 0xE0) == (byte) 0xE0)) return;
        throw ApiException.badRequest("file content does not match declared audio/mpeg type");
    }

    private static void require(byte[] data, String label, int... magic) {
        requireAt(data, 0, label, magic);
    }

    private static void requireAt(byte[] data, int offset, String label, int... magic) {
        if (data.length < offset + magic.length) {
            throw ApiException.badRequest("truncated " + label + " upload");
        }
        for (int i = 0; i < magic.length; i++) {
            if ((data[offset + i] & 0xFF) != (magic[i] & 0xFF)) {
                throw ApiException.badRequest(
                        "file content does not match declared Content-Type (" + label + ")");
            }
        }
    }

    private static boolean startsWith(byte[] data, int... magic) {
        if (data.length < magic.length) return false;
        for (int i = 0; i < magic.length; i++) {
            if ((data[i] & 0xFF) != magic[i]) return false;
        }
        return true;
    }
}
