package it.adrian.code.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Encrypts message bodies at rest with the server's AES master key (the same
 * one that signs JWTs). All ciphertext is prefixed with {@code enc:} so legacy
 * plaintext rows in the database remain readable: any value not starting with
 * the marker is returned verbatim.
 *
 * <p><strong>Important:</strong> this is encryption-at-rest with admin
 * override (the server holds the key and decrypts on read), NOT real
 * end-to-end encryption. Admin {@code /admin/inspect/.../conversation/...}
 * passes through the same decoder and sees plaintext — by design, for
 * moderation. Documented in {@code DOCUMENTATION.md} under "Note sicurezza".
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageCryptoService {

    private static final String MARKER = "enc:";

    private final CryptoService crypto;

    /***
     *
     * @param plain message body in clear
     * @return ciphertext with {@code enc:} prefix, ready to be stored in Mongo.
     *         Null/empty inputs are returned unchanged.
     */
    public String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return plain;
        try {
            return MARKER + crypto.sign(plain);
        } catch (Exception e) {
            throw it.adrian.code.web.exception.ApiException.internal("message encryption unavailable");
        }
    }

    /***
     *
     * @param stored value as read from Mongo
     * @return plaintext when the value is encrypted, the value verbatim
     *         otherwise (legacy rows, plus null-safety).
     */
    public String decrypt(String stored) {
        if (stored == null || !stored.startsWith(MARKER)) return stored;
        try {
            return crypto.read(stored.substring(MARKER.length()));
        } catch (Exception e) {
            log.warn("Stored message could not be decoded");
            return "[unavailable]";
        }
    }
}
