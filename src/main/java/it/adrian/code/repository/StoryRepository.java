package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.TimeUtil;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * MongoDB persistence for the {@code stories} collection: short-lived media
 * posts that expire after the configured TTL window (24h by default).
 */
@Repository
public class StoryRepository {

    private final MongoCollection<Document> stories;
    private final MongoCollection<Document> users;

    public StoryRepository(MongoDatabase database) {
        this.stories = database.getCollection(CollectionNames.STORIES);
        this.users = database.getCollection(CollectionNames.USERS);
        stories.createIndex(new Document("created_at", -1));
        stories.createIndex(new Document("user_id", 1).append("created_at", -1));
    }

    /***
     *
     * @param userId author user id
     * @param mediaUrl public URL of the uploaded media file
     * @param mediaType MIME type (image/jpg, image/png, video/mp4)
     * @param caption optional caption text (may be null)
     * @return the generated story id.
     */
    public String create(String userId, String mediaUrl, String mediaType, String caption) {
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (stories.find(Filters.eq("_id", id)).first() != null);
        Document doc = new Document()
                .append("_id", id)
                .append("user_id", userId)
                .append("media_url", mediaUrl)
                .append("media_type", mediaType)
                .append("caption", caption == null ? "" : caption)
                .append("created_at", TimeUtil.nowSeconds());
        stories.insertOne(doc);
        return id;
    }

    /***
     *
     * @param storyId unique story id
     * @return the raw story document, if present.
     */
    public Optional<Document> findById(String storyId) {
        return Optional.ofNullable(stories.find(Filters.eq("_id", storyId)).first());
    }

    /***
     *
     * @param storyId story id to delete
     * @param authorId expected author user id; deletion only proceeds when this
     *                 matches the document's stored author
     * @return true if the story was removed (author matched + existed).
     */
    public boolean deleteIfOwned(String storyId, String authorId) {
        // Hide immediately. Keep the key until the storage deletion has succeeded.
        return stories.updateOne(Filters.and(Filters.eq("_id", storyId), Filters.eq("user_id", authorId)),
                new Document("$set", new Document("removed", true))).getMatchedCount() == 1;
    }

    /***
     *
     * @param userId author user id
     * @param ttlSeconds story lifetime in seconds; older stories are excluded
     * @return active stories newer than {@code now - ttlSeconds}.
     */
    public List<Document> activeFor(String userId, long ttlSeconds) {
        long cutoff = TimeUtil.nowSeconds() - ttlSeconds;
        Bson filter = Filters.and(
                Filters.eq("user_id", userId),
                Filters.ne("removed", true), Filters.gt("created_at", cutoff)
        );
        List<Document> out = new ArrayList<>();
        for (Document d : stories.find(filter)) out.add(d);
        return out;
    }
    /** One projected query for all mutually visible contacts, including the viewer. */
    public List<Document> authors(String viewer) {
        Document me = users.find(Filters.eq("_id", viewer))
                .projection(new Document("friends", 1).append("enemies", 1)).first();
        if (me == null) return List.of();
        var contacts = new java.util.HashSet<>(me.getList("friends", String.class, List.of()));
        contacts.removeAll(me.getList("enemies", String.class, List.of()));
        return users.find(Filters.or(Filters.eq("_id", viewer), Filters.and(
                Filters.in("_id", contacts), Filters.eq("friends", viewer), Filters.ne("enemies", viewer))))
                .projection(new Document("username", 1).append("profile_pic", 1)).into(new ArrayList<>());
    }

    public List<Document> activeFor(java.util.Set<String> ids, long ttl) {
        return stories.find(Filters.and(Filters.in("user_id", ids), Filters.ne("removed", true),
                Filters.gt("created_at", TimeUtil.nowSeconds() - ttl)))
                .sort(new Document("created_at", -1).append("_id", -1)).limit(200).into(new ArrayList<>());
    }

    public Document claimExpired(long ttl) {
        long now = TimeUtil.nowSeconds();
        Bson ready = Filters.or(Filters.exists("retry_after", false), Filters.lte("retry_after", now));
        Bson expired = Filters.or(Filters.eq("removed", true), Filters.lte("created_at", now - ttl));
        return stories.findOneAndUpdate(Filters.and(ready, expired),
                new Document("$set", new Document("retry_after", now + 300)));
    }

    public void finishRemoval(String id) {
        stories.deleteOne(Filters.eq("_id", id));
    }
}
