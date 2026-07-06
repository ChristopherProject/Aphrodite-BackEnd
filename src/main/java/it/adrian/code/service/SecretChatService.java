package it.adrian.code.service;

import it.adrian.code.repository.E2ePublicKeyRepository;
import it.adrian.code.repository.SecretBackupRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Secret (E2E) chat: the server stores only public keys and relays opaque
 * ciphertext envelopes over SSE/HTTP relay. Message bodies are never written to
 * MongoDB — history lives exclusively in the client's IndexedDB.
 */
@Service
@RequiredArgsConstructor
public class SecretChatService {

    private static final int MAX_PUBLIC_KEY_B64 = 512;
    private static final int MAX_BACKUP_CIPHERTEXT_B64 = 5 * 1024 * 1024;
    private static final long MAX_ENCRYPTED_MEDIA_BYTES = 50L * 1024 * 1024;

    private final E2ePublicKeyRepository keys;
    private final SecretBackupRepository backups;
    private final UserRepository users;
    private final SocialService social;
    private final RestrictionService restrictions;
    private final StorageService storage;

    /***
     * @param userId    authenticated user
     * @param publicKey SPKI Base64 ECDH P-256 public key
     */
    public void registerPublicKey(String userId, String publicKey) {
        if (publicKey == null || publicKey.isBlank() || publicKey.length() > MAX_PUBLIC_KEY_B64) {
            throw ApiException.badRequest("invalid public key");
        }
        keys.upsert(userId, publicKey.trim());
    }

    /***
     * @param callerUserId requester
     * @param peerUserId   target peer
     * @return peer's public key when friendship/block gates pass.
     */
    public Map<String, Object> peerPublicKey(String callerUserId, String peerUserId) {
        assertCanCommunicate(callerUserId, peerUserId);
        Document doc = keys.findByUserId(peerUserId)
                .orElseThrow(() -> ApiException.notFound("peer has no E2E key registered"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user_id", peerUserId);
        out.put("public_key", doc.getString("public_key"));
        out.put("updated_at", doc.getLong("updated_at"));
        return out;
    }

    /***
     * @param callerUserId authenticated user
     * @return own registered public key, if any.
     */
    public Optional<Map<String, Object>> ownPublicKey(String callerUserId) {
        return keys.findByUserId(callerUserId).map(doc -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("user_id", callerUserId);
            out.put("public_key", doc.getString("public_key"));
            out.put("updated_at", doc.getLong("updated_at"));
            return out;
        });
    }

    /***
     * Validates whether a secret-message envelope may be relayed. The server
     * inspects only routing metadata — never ciphertext content.
     *
     * @param fromId sender (authenticated)
     * @param toId   recipient
     * @return true when relay is allowed.
     */
    public boolean canRelay(String fromId, String toId) {
        try {
            assertCanCommunicate(fromId, toId);
            return true;
        } catch (ApiException e) {
            return false;
        }
    }

    /***
     * Returns the per-account backup key used for automatic multi-device sync.
     * Only callable by the authenticated owner over TLS.
     */
    public Map<String, Object> backupKeyForUser(String userId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("backupKey", keys.getOrCreateBackupKey(userId));
        return out;
    }

    /***
     * Stores an encrypted backup blob (opaque on the wire/at rest for ops).
     */
    public void saveBackup(String userId, String iv, String ciphertext, long version) {
        validateBackupFields(iv, ciphertext, version);
        backups.upsert(userId, iv.trim(), ciphertext.trim(), version);
    }

    /***
     * @param userId owner
     * @return encrypted backup metadata + blob, or empty when none exists.
     */
    public Optional<Map<String, Object>> loadBackup(String userId) {
        return backups.findByUserId(userId).map(doc -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("iv", doc.getString("iv"));
            out.put("ciphertext", doc.getString("ciphertext"));
            out.put("version", doc.getLong("version"));
            out.put("updated_at", doc.getLong("updated_at"));
            return out;
        });
    }

    /***
     * Uploads client-encrypted media bytes to object storage. File is opaque
     * ({@code application/octet-stream}, {@code .enc} extension).
     *
     * @return public URL of the encrypted object
     */
    public String uploadEncryptedMedia(java.io.InputStream input, String userId) {
        restrictions.assertAllowed(userId, RestrictionService.RESTRICT_MEDIA);
        try {
            byte[] bytes = input.readAllBytes();
            if (bytes.length > MAX_ENCRYPTED_MEDIA_BYTES) {
                throw ApiException.badRequest("encrypted media too large");
            }
            return storage.upload(new java.io.ByteArrayInputStream(bytes), userId, "enc",
                    "application/octet-stream", "secret-media");
        } catch (java.io.IOException e) {
            throw ApiException.internal("encrypted media upload failed");
        }
    }

    private void validateBackupFields(String iv, String ciphertext, long version) {
        if (iv == null || iv.isBlank() || iv.length() > 64) {
            throw ApiException.badRequest("invalid backup iv");
        }
        if (ciphertext == null || ciphertext.isBlank() || ciphertext.length() > MAX_BACKUP_CIPHERTEXT_B64) {
            throw ApiException.badRequest("invalid backup ciphertext");
        }
        if (version < 1) {
            throw ApiException.badRequest("invalid backup version");
        }
    }

    private void assertCanCommunicate(String fromId, String toId) {
        restrictions.assertAllowed(fromId, RestrictionService.RESTRICT_MESSAGE);
        if (users.findById(toId).isEmpty()) {
            throw ApiException.notFound("peer not found");
        }
        if (social.eitherBlocked(fromId, toId)) {
            throw ApiException.forbidden("blocked");
        }
        if (!social.areFriends(fromId, toId)) {
            throw ApiException.forbidden("not friends");
        }
    }
}
