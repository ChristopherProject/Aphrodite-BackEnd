package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.MongoException;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * Opaque encrypted backups for secret-chat history. Ciphertext is produced
 * client-side and snapshots are created explicitly by their owner.
 */
@Repository
public class SecretBackupRepository {

    private final MongoCollection<Document> backups;

    public SecretBackupRepository(MongoDatabase database) {
        this.backups = database.getCollection(CollectionNames.SECRET_CHAT_BACKUPS);
    }

    // Do not silently overwrite a snapshot made by another device.
    public boolean replace(String owner, String iv, String ciphertext, long expected, long version) {
        Document doc = new Document("_id", owner).append("format", 2)
                .append("iv", iv).append("ciphertext", ciphertext)
                .append("version", version).append("updated_at", TimeUtil.nowSeconds());
        if (expected == 0) {
            try {
                backups.insertOne(doc);
                return true;
            } catch (MongoException conflict) {
                if (conflict.getCode() == 11000) return false;
                throw conflict;
            }
        }
        return backups.replaceOne(Filters.and(Filters.eq("_id", owner),
                Filters.eq("version", expected)), doc).getMatchedCount() == 1;
    }

    public boolean removeVersion(String userId, long expected) {
        return backups.deleteOne(Filters.and(Filters.eq("_id", userId),
                Filters.eq("version", expected))).getDeletedCount() == 1;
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
