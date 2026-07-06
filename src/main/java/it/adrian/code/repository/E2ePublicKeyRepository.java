package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Updates;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/**
 * Public ECDH identity keys and server-managed backup keys for secret chat.
 * Private ECDH keys never leave the client; backup keys are issued to the
 * authenticated account for automatic multi-device sync (opaque blobs only).
 */
@Repository
public class E2ePublicKeyRepository {

    private static final int BACKUP_KEY_BYTES = 32;
    private static final SecureRandom RNG = new SecureRandom();

    private final MongoCollection<Document> keys;

    public E2ePublicKeyRepository(MongoDatabase database) {
        this.keys = database.getCollection(CollectionNames.E2E_PUBLIC_KEYS);
    }

    /***
     * @param userId    key owner
     * @param publicKey SPKI-encoded ECDH P-256 public key (Base64)
     */
    public void upsert(String userId, String publicKey) {
        Optional<Document> existing = findByUserId(userId);
        Document doc = new Document()
                .append("_id", userId)
                .append("public_key", publicKey)
                .append("updated_at", TimeUtil.nowSeconds());
        existing.flatMap(d -> Optional.ofNullable(d.getString("backup_key")))
                .ifPresent(k -> doc.append("backup_key", k));
        keys.replaceOne(Filters.eq("_id", userId), doc, new ReplaceOptions().upsert(true));
    }

    /***
     * @param userId account owner (must match authenticated caller)
     * @return existing or freshly generated backup key (Base64 raw AES-256).
     */
    public String getOrCreateBackupKey(String userId) {
        Optional<Document> existing = findByUserId(userId);
        if (existing.isPresent()) {
            String current = existing.get().getString("backup_key");
            if (current != null && !current.isBlank()) return current;
        }
        byte[] raw = new byte[BACKUP_KEY_BYTES];
        RNG.nextBytes(raw);
        String encoded = Base64.getEncoder().encodeToString(raw);
        if (existing.isPresent()) {
            keys.updateOne(Filters.eq("_id", userId), Updates.set("backup_key", encoded));
        } else {
            Document doc = new Document()
                    .append("_id", userId)
                    .append("backup_key", encoded)
                    .append("updated_at", TimeUtil.nowSeconds());
            keys.insertOne(doc);
        }
        return encoded;
    }

    /***
     * @param userId target user
     * @return public key document when registered.
     */
    public Optional<Document> findByUserId(String userId) {
        return Optional.ofNullable(keys.find(Filters.eq("_id", userId)).first());
    }

    /***
     * @param userId user whose keys should be removed.
     */
    public void delete(String userId) {
        keys.deleteOne(Filters.eq("_id", userId));
    }
}
