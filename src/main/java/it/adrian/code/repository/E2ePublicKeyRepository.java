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
 * Public ECDH identity keys for secret-chat E2E. Only the public half is stored;
 * private keys never leave the client device.
 */
@Repository
public class E2ePublicKeyRepository {

    private final MongoCollection<Document> keys;

    public E2ePublicKeyRepository(MongoDatabase database) {
        this.keys = database.getCollection(CollectionNames.E2E_PUBLIC_KEYS);
    }

    /***
     * @param userId    key owner
     * @param publicKey SPKI-encoded ECDH P-256 public key (Base64)
     */
    public void upsert(String userId, String publicKey) {
        Document doc = new Document()
                .append("_id", userId)
                .append("public_key", publicKey)
                .append("updated_at", TimeUtil.nowSeconds());
        keys.replaceOne(Filters.eq("_id", userId), doc, new ReplaceOptions().upsert(true));
    }

    /***
     * @param userId target user
     * @return public key document when registered.
     */
    public Optional<Document> findByUserId(String userId) {
        return Optional.ofNullable(keys.find(Filters.eq("_id", userId)).first());
    }

    /***
     * @param userId user whose public key should be removed.
     */
    public void delete(String userId) {
        keys.deleteOne(Filters.eq("_id", userId));
    }
}
