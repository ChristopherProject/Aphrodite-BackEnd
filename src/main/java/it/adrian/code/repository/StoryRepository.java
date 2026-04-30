package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.result.DeleteResult;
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

    public StoryRepository(MongoDatabase database) {
        this.stories = database.getCollection(CollectionNames.STORIES);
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
        DeleteResult res = stories.deleteOne(Filters.and(
                Filters.eq("_id", storyId),
                Filters.eq("user_id", authorId)
        ));
        return res.getDeletedCount() > 0;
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
                Filters.gt("created_at", cutoff)
        );
        List<Document> out = new ArrayList<>();
        for (Document d : stories.find(filter)) out.add(d);
        return out;
    }
}
