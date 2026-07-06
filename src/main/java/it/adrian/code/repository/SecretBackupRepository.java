package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * Opaque encrypted backups for secret-chat history. The server cannot decrypt
 * these blobs — only stores ciphertext for multi-device restore.
 */
@Repository
public class SecretBackupRepository {

    private final MongoCollection<Document> backups;

    public SecretBackupRepository(MongoDatabase database) {
        this.backups = database.getCollection(CollectionNames.SECRET_CHAT_BACKUPS);
    }

    /***
     * @param userId     backup owner
     * @param salt       PBKDF2 salt (public, required for multi-device)
     * @param iv         AES-GCM IV (Base64)
     * @param ciphertext encrypted backup blob (Base64)
     * @param version    monotonic client version for conflict detection
     */
    public void upsert(String userId, String salt, String iv, String ciphertext, long version) {
        Document doc = new Document()
                .append("_id", userId)
                .append("salt", salt)
                .append("iv", iv)
                .append("ciphertext", ciphertext)
                .append("version", version)
                .append("updated_at", TimeUtil.nowSeconds());
        backups.replaceOne(Filters.eq("_id", userId), doc, new ReplaceOptions().upsert(true));
    }

    /***
     * @param userId owner
     * @return backup document when present.
     */
    public Optional<Document> findByUserId(String userId) {
        return Optional.ofNullable(backups.find(Filters.eq("_id", userId)).first());
    }

    /***
     * @param userId owner
     */
    public void delete(String userId) {
        backups.deleteOne(Filters.eq("_id", userId));
    }
}
