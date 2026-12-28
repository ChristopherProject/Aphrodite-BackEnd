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
 * A public key directory, opaque media store and opt-in encrypted snapshots.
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
     * @param publicKey versioned public encryption key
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
            return users.messageRelationship(fromId, toId).filter(pair -> !pair.blocked() && pair.mutual()
                    && !PrivacyService.NOBODY.equals(pair.policy())).isPresent();
        } catch (ApiException e) {
            return false;
        }
    }

    // Explicit recovery for pre-upgrade data only. No new server-issued keys.
    public Map<String, Object> legacyRecovery(String userId) {
        backups.findByUserId(userId).filter(d -> !d.containsKey("format"))
                .orElseThrow(() -> ApiException.notFound("no legacy snapshot"));
        String key = keys.findByUserId(userId).map(row -> row.getString("backup_key"))
                .orElseThrow(() -> ApiException.notFound("no legacy key"));
        return Map.of("backupKey", key);
    }

    private static ApiException stale() {
        return new ApiException(org.springframework.http.HttpStatus.CONFLICT, "snapshot changed");
    }

    public void deleteBackup(String userId, long version) {
        if (version <= 0 || !backups.removeVersion(userId, version)) throw stale();
        keys.retireLegacyKey(userId);
    }

    public void saveBackup(String userId, String iv, String ciphertext, long version, long expected, long format) {
        validateBackupFields(iv, ciphertext, version);
        if (format != 2 || expected < 0 || version <= expected || version > 9007199254740991L)
            throw ApiException.badRequest("invalid snapshot version");
        try {
            var decoder = java.util.Base64.getDecoder();
            if (decoder.decode(iv).length != 12 || decoder.decode(ciphertext).length < 16)
                throw ApiException.badRequest("invalid snapshot");
        } catch (IllegalArgumentException invalid) {
            throw ApiException.badRequest("invalid snapshot encoding");
        }
        if (!backups.replace(userId, iv, ciphertext, expected, version)) throw stale();
        keys.retireLegacyKey(userId);
    }

    /***
     * @param userId owner
     * @return encrypted backup metadata + blob, or empty when none exists.
     */
    public Optional<Map<String, Object>> loadBackup(String userId) {
        return backups.findByUserId(userId).map(doc -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("format", doc.getInteger("format", 1));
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
    public String uploadEncryptedMedia(java.io.InputStream input, String userId, String peerId) {
        if (storage.isLocal() || peerId != null) {
            if (peerId == null || peerId.isBlank()) throw ApiException.badRequest("missing peer");
            assertCanCommunicate(userId, peerId);
        }
        restrictions.assertAllowed(userId, RestrictionService.RESTRICT_MEDIA);
        try {
            byte[] bytes = input.readNBytes((int) MAX_ENCRYPTED_MEDIA_BYTES + 1);
            if (bytes.length > MAX_ENCRYPTED_MEDIA_BYTES) {
                throw ApiException.badRequest("encrypted media too large");
            }
            return storage.uploadEncrypted(bytes, userId, peerId);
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
