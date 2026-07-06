package it.adrian.code.util;

import it.adrian.code.web.exception.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MediaMagicValidatorTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x01};
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] EXE_AS_JPEG = {0x4D, 0x5A, 0x00, 0x00};

    @Test
    void acceptsValidJpeg() {
        assertDoesNotThrow(() -> MediaMagicValidator.assertMatches(JPEG, "image/jpeg"));
    }

    @Test
    void acceptsValidPng() {
        assertDoesNotThrow(() -> MediaMagicValidator.assertMatches(PNG, "image/png"));
    }

    @Test
    void rejectsMismatchedContent() {
        assertThrows(ApiException.class,
                () -> MediaMagicValidator.assertMatches(EXE_AS_JPEG, "image/jpeg"));
    }

    @Test
    void rejectsEmptyUpload() {
        assertThrows(ApiException.class,
                () -> MediaMagicValidator.assertMatches(new byte[]{0x01}, "image/png"));
    }
}
