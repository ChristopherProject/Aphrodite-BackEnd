package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Public device identity. Legacy recovery material can only be retired, never issued. */
@Repository
public class E2ePublicKeyRepository {

    private final MongoCollection<Document> keys;

    public E2ePublicKeyRepository(MongoDatabase database) {
        this.keys = database.getCollection(CollectionNames.E2E_PUBLIC_KEYS);
    }

    public void upsert(String userId, String publicKey) {
        keys.updateOne(Filters.eq("_id", userId), Updates.combine(
                Updates.set("public_key", publicKey), Updates.set("updated_at", TimeUtil.nowSeconds())),
                new UpdateOptions().upsert(true));
    }

    public void retireLegacyKey(String userId) {
        keys.updateOne(Filters.eq("_id", userId), Updates.unset("backup_key"));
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
