package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.DeleteResult;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.bson.types.Binary;
import org.springframework.stereotype.Repository;

import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Persists symmetric chain ratchet state per {@code key_id}. Only
 * {@code chain_key} and {@code skip_cache} are stored long-term; message keys
 * live briefly in the skip cache and are consumed on first use.
 */
@Repository
public class ChainKeyRepository {

    private final MongoCollection<Document> chains;

    public ChainKeyRepository(MongoDatabase database) {
        this.chains = database.getCollection(CollectionNames.CHAIN_KEYS);
        try {
            chains.createIndex(Indexes.ascending("expires_at"),
                    new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
            chains.createIndex(Indexes.ascending("user_id"));
        } catch (Exception ignored) {}
    }

    /***
     * @param userId     owner of the chain
     * @param chainKey   {@code chain_key_0} (32 bytes)
     * @param ttlSeconds document TTL
     * @return newly minted {@code key_id}.
     */
    public String create(String userId, byte[] chainKey, long ttlSeconds) {
        String keyId = UUID.randomUUID().toString();
        Date expires = new Date((TimeUtil.nowSeconds() + ttlSeconds) * 1000);
        Document doc = new Document()
                .append("_id", keyId)
                .append("user_id", userId)
                .append("chain_key", encodeKey(chainKey))
                .append("expected_counter", 0)
                .append("skip_cache", new Document())
                .append("created_at", TimeUtil.nowSeconds())
                .append("expires_at", expires);
        chains.insertOne(doc);
        return keyId;
    }

    /***
     * @param keyId chain identifier
     * @return chain document when present and not expired.
     */
    public Optional<Document> findByKeyId(String keyId) {
        return Optional.ofNullable(chains.find(Filters.eq("_id", keyId)).first());
    }

    /***
     * Atomically replaces ratchet state after a verified request.
     *
     * @param keyId            chain identifier
     * @param newChainKey      advanced chain key
     * @param newCounter       next expected index
     * @param updatedSkipCache skip cache document (index → {key, expires_at})
     */
    public void updateState(String keyId, byte[] newChainKey, int newCounter, Document updatedSkipCache) {
        chains.updateOne(
                Filters.eq("_id", keyId),
                Updates.combine(
                        Updates.set("chain_key", encodeKey(newChainKey)),
                        Updates.set("expected_counter", newCounter),
                        Updates.set("skip_cache", updatedSkipCache)));
    }

    /***
     * @param keyId chain identifier
     */
    public void invalidate(String keyId) {
        chains.deleteOne(Filters.eq("_id", keyId));
    }

    /***
     * @param userId target user (logout-all / account ban)
     * @return number of chains removed.
     */
    public long invalidateAllForUser(String userId) {
        DeleteResult res = chains.deleteMany(Filters.eq("user_id", userId));
        return res.getDeletedCount();
    }

    /***
     * @param doc Mongo document field
     * @return decoded chain key bytes.
     */
    public static byte[] decodeKey(Object doc) {
        if (doc instanceof Binary b) return b.getData();
        if (doc instanceof String s) return Base64.getDecoder().decode(s);
        throw new IllegalArgumentException("unsupported chain_key encoding");
    }

    /***
     * @param key raw bytes
     * @return BSON-safe storage form.
     */
    public static Binary encodeKey(byte[] key) {
        return new Binary(key);
    }

    /***
     * @param skipCacheDocument persisted skip cache
     * @param index             request index
     * @return message key bytes when cached and not expired.
     */
    @SuppressWarnings("unchecked")
    public static Optional<byte[]> getSkipEntry(Document skipCacheDocument, int index) {
        if (skipCacheDocument == null) return Optional.empty();
        Document entry = skipCacheDocument.get(String.valueOf(index), Document.class);
        if (entry == null) return Optional.empty();
        Long expiresAt = entry.getLong("expires_at");
        if (expiresAt != null && expiresAt < TimeUtil.nowSeconds()) return Optional.empty();
        Object keyField = entry.get("key");
        if (keyField == null) return Optional.empty();
        return Optional.of(decodeKey(keyField));
    }

    /***
     * @param skipCacheDocument existing cache (may be null)
     * @param index             skip index
     * @param messageKey        derived message key to store
     * @param ttlSeconds        entry lifetime
     * @param maxEntries        hard cap — oldest entries evicted first
     * @return updated cache document ready for persistence.
     */
    @SuppressWarnings("unchecked")
    public static Document putSkipEntry(Document skipCacheDocument, int index, byte[] messageKey,
                                        long ttlSeconds, int maxEntries) {
        Document cache = skipCacheDocument == null ? new Document() : new Document(skipCacheDocument);
        long expiresAt = TimeUtil.nowSeconds() + ttlSeconds;
        cache.put(String.valueOf(index), new Document()
                .append("key", encodeKey(messageKey))
                .append("expires_at", expiresAt));
        pruneSkipCache(cache, maxEntries);
        return cache;
    }

    /***
     * @param skipCacheDocument cache document
     * @param index             consumed skip index
     * @return cache with the entry removed (single-use guarantee).
     */
    public static Document removeSkipEntry(Document skipCacheDocument, int index) {
        if (skipCacheDocument == null) return new Document();
        Document cache = new Document(skipCacheDocument);
        cache.remove(String.valueOf(index));
        return cache;
    }

    /***
     * Drops expired entries and enforces {@code maxEntries} by evicting the
     * lowest indices first (they are the oldest skipped slots).
     */
    @SuppressWarnings("unchecked")
    private static void pruneSkipCache(Document cache, int maxEntries) {
        long now = TimeUtil.nowSeconds();
        cache.entrySet().removeIf(e -> {
            Document entry = (Document) e.getValue();
            Long exp = entry.getLong("expires_at");
            return exp != null && exp < now;
        });
        if (cache.size() <= maxEntries) return;
        Map<String, Document> sorted = new LinkedHashMap<>();
        cache.keySet().stream()
                .map(Integer::parseInt)
                .sorted()
                .forEach(i -> sorted.put(String.valueOf(i), cache.get(String.valueOf(i), Document.class)));
        Document trimmed = new Document();
        sorted.entrySet().stream()
                .skip(Math.max(0, sorted.size() - maxEntries))
                .forEach(e -> trimmed.put(e.getKey(), e.getValue()));
        cache.clear();
        cache.putAll(trimmed);
    }
}
