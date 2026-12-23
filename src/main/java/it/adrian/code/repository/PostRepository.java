package it.adrian.code.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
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
 * MongoDB persistence for the {@code posts} collection — Instagram/Twitter style
 * timeline content with likes and inline comments. Reads are cursor-paginated
 * by descending {@code created_at} and {@code _id} for posts created in the same second.
 */
@Repository
public class PostRepository {

    public static final String COLLECTION = "posts";

    private final MongoCollection<Document> posts;

    public PostRepository(MongoDatabase database) {
        this.posts = database.getCollection(COLLECTION);
    }

    /***
     *
     * @param authorId user id of the post author
     * @param content text body (may be empty if the post is media-only)
     * @param mediaUrl public URL of the optional attached media (may be null)
     * @param mediaType MIME type of the attached media (may be null)
     * @return the generated post id.
     */
    public String create(String authorId, String content, String mediaUrl, String mediaType) {
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (posts.find(Filters.eq("_id", id)).first() != null);
        Document doc = new Document()
                .append("_id", id)
                .append("author_id", authorId)
                .append("content", content == null ? "" : content)
                .append("media_url", mediaUrl)
                .append("media_type", mediaType)
                .append("likes", new ArrayList<String>())
                .append("comments", new ArrayList<Document>())
                .append("created_at", TimeUtil.nowSeconds());
        posts.insertOne(doc);
        return id;
    }

    /***
     *
     * @param authorId user id of the reposting author
     * @param origin attribution document (post_id + author_id + author_username
     *               of the original post)
     * @return the generated post id of the repost.
     */
    public String createRepost(String authorId, Document origin) {
        String id;
        do {
            id = IdGenerator.generateRandomId();
        } while (posts.find(Filters.eq("_id", id)).first() != null);
        Document doc = new Document()
                .append("_id", id)
                .append("author_id", authorId)
                .append("content", "")
                .append("reposted_from", origin)
                .append("likes", new ArrayList<String>())
                .append("comments", new ArrayList<Document>())
                .append("created_at", TimeUtil.nowSeconds());
        posts.insertOne(doc);
        return id;
    }

    /***
     *
     * @param postId unique post id
     * @return the raw post document, if present.
     */
    public Optional<Document> findById(String postId) {
        return Optional.ofNullable(posts.find(Filters.eq("_id", postId)).first());
    }

    /**
     * @param authorId optional author filter
     * @param cursor creation time of the last post on the previous page, in epoch seconds
     * @param cursorId id of that post, omitted by clients using a timestamp alone
     * @param limit max number of posts to return
     * @return the next page of posts, ordered by most recent first.
     */
    public List<Document> page(String authorId, Long cursor, String cursorId, int limit) {
        Bson filter = authorId == null ? new Document() : Filters.eq("author_id", authorId);
        if (cursor != null) {
            Bson older = Filters.lt("created_at", cursor);
            if (cursorId != null) {
                older = Filters.or(older, Filters.and(
                        Filters.eq("created_at", cursor), Filters.lt("_id", cursorId)));
            }
            filter = authorId == null ? older : Filters.and(filter, older);
        }
        return posts.find(filter)
                .sort(Sorts.descending("created_at", "_id"))
                .limit(limit)
                .into(new ArrayList<>());
    }

    /***
     *
     * @param postId post being liked
     * @param userId user adding their like (idempotent — already-liked is a no-op)
     * @return true if the like was newly added, false if already present.
     */
    public boolean like(String postId, String userId) {
        return posts.updateOne(Filters.eq("_id", postId), Updates.addToSet("likes", userId))
                .getModifiedCount() > 0;
    }

    /***
     *
     * @param postId post being unliked
     * @param userId user removing their like
     */
    public void unlike(String postId, String userId) {
        posts.updateOne(Filters.eq("_id", postId), Updates.pull("likes", userId));
    }

    /***
     *
     * @param postId post receiving the comment
     * @param authorId comment author user id
     * @param content comment text body
     * @return the generated comment id, empty if the post was not found.
     */
    public Optional<String> addComment(String postId, String authorId, String content) {
        String commentId = IdGenerator.generateRandomId();
        Document comment = new Document("comment_id", commentId)
                .append("author_id", authorId)
                .append("content", content)
                .append("created_at", TimeUtil.nowSeconds());
        return posts.updateOne(Filters.eq("_id", postId), Updates.push("comments", comment))
                .getMatchedCount() > 0 ? Optional.of(commentId) : Optional.empty();
    }

    /***
     *
     * @param postId post to delete
     * @param authorId expected author user id; deletion only proceeds when this
     *                 matches the document's stored author
     * @return true if a post was deleted.
     */
    public boolean deleteIfOwned(String postId, String authorId) {
        DeleteResult res = posts.deleteOne(Filters.and(
                Filters.eq("_id", postId),
                Filters.eq("author_id", authorId)
        ));
        return res.getDeletedCount() > 0;
    }
}
