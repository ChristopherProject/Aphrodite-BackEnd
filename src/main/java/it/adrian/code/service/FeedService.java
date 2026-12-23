package it.adrian.code.service;

import it.adrian.code.repository.PostRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Instagram/Twitter-style feed: post creation (text + optional media), cursor
 * pagination for lazy loading, likes and comments. Feed entries returned to
 * the caller include the author's like count and a flag indicating whether the
 * caller has already liked the post.
 */
@Service
@RequiredArgsConstructor
public class FeedService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;
    public static final int MAX_POST_CONTENT_LENGTH = 5000;
    public static final int MAX_COMMENT_LENGTH = 1000;

    private final PostRepository posts;
    private final MediaService media;
    private final UserService users;
    private final SocialService social;
    private final RestrictionService restrictions;

    /***
     *
     * @param authorId author user id
     * @param content post text body (may be empty when posting media-only)
     * @param mediaInput optional media binary stream (null when text-only)
     * @param contentType Content-Type of the media (ignored if mediaInput null)
     * @return the new post id.
     */
    public String create(String authorId, String content, InputStream mediaInput, String contentType) {
        restrictions.assertAllowed(authorId, RestrictionService.RESTRICT_POST);
        if (content != null && content.length() > MAX_POST_CONTENT_LENGTH) {
            throw ApiException.badRequest("post content must be at most "
                    + MAX_POST_CONTENT_LENGTH + " characters");
        }
        String mediaUrl = null;
        String mediaType = null;
        if (mediaInput != null && contentType != null) {
            MediaService.StoryUpload uploaded = media.uploadStoryMedia(mediaInput, authorId, contentType);
            mediaUrl = uploaded.mediaUrl();
            mediaType = uploaded.mediaType();
        }
        return posts.create(authorId, content, mediaUrl, mediaType);
    }

    /***
     *
     * @param authorId user id who is reposting
     * @param originalPostId post id being reposted (must exist)
     * @return the new repost id; empty if the original is missing.
     */
    public java.util.Optional<String> repost(String authorId, String originalPostId) {
        restrictions.assertAllowed(authorId, RestrictionService.RESTRICT_POST);
        var orig = posts.findById(originalPostId);
        if (orig.isEmpty()) return java.util.Optional.empty();
        Document origDoc = orig.get();
        // A repost stores the original text, media and attribution only in this snapshot.
        Document origin = origDoc.get("reposted_from", Document.class);
        if (origin != null) {
            return java.util.Optional.of(posts.createRepost(authorId, origin));
        }
        String origAuthorId = origDoc.getString("author_id");
        Map<String, Object> attribution = new LinkedHashMap<>();
        attribution.put("post_id", originalPostId);
        attribution.put("author_id", origAuthorId);
        users.findById(origAuthorId).ifPresent(u -> attribution.put("author_username", u.get("username")));
        attribution.put("content", origDoc.getString("content"));
        attribution.put("media_url", origDoc.getString("media_url"));
        attribution.put("media_type", origDoc.getString("media_type"));
        return java.util.Optional.of(posts.createRepost(authorId, new Document(attribution)));
    }

    /***
     *
     * @param viewerId caller user id (used to compute liked-by-me)
     * @param authorId optional author filter
     * @param cursor timestamp returned by a previous page (null for first)
     * @param cursorId id returned alongside the timestamp to break ties
     * @param limit page size (clamped to {@code [1, MAX_PAGE_SIZE]})
     * @return posts and the next cursor pair, both cursor fields null at the end.
     */
    public Map<String, Object> page(String viewerId, String authorId, Long cursor, String cursorId, Integer limit) {
        if (cursorId != null && (cursor == null || cursorId.isBlank())) {
            throw ApiException.badRequest("cursorId must be non-empty and supplied with cursor");
        }
        int pageSize = limit == null ? DEFAULT_PAGE_SIZE : Math.min(MAX_PAGE_SIZE, Math.max(1, limit));
        List<Document> raw = posts.page(authorId, cursor, cursorId, pageSize + 1);
        boolean hasMore = raw.size() > pageSize;
        List<Map<String, Object>> items = new ArrayList<>(pageSize);
        for (int i = 0; i < Math.min(pageSize, raw.size()); i++) {
            items.add(toView(raw.get(i), viewerId));
        }
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("items", items);
        page.put("nextCursor", hasMore ? items.get(pageSize - 1).get("created_at") : null);
        page.put("nextCursorId", hasMore ? items.get(pageSize - 1).get("post_id") : null);
        return page;
    }

    /***
     *
     * @param postId post being liked
     * @param userId caller user id
     * @return true on insertion, false if the post is missing or already liked.
     */
    public boolean like(String postId, String userId) {
        return posts.like(postId, userId);
    }

    /***
     *
     * @param postId post being unliked
     * @param userId caller user id
     */
    public void unlike(String postId, String userId) {
        posts.unlike(postId, userId);
    }

    /***
     *
     * @param postId post receiving the comment
     * @param authorId comment author user id
     * @param text comment body
     * @return the new comment id; empty if the post does not exist.
     */
    public java.util.Optional<String> comment(String postId, String authorId, String text) {
        if (text == null || text.isBlank()) {
            throw ApiException.badRequest("comment text is required");
        }
        if (text.length() > MAX_COMMENT_LENGTH) {
            throw ApiException.badRequest("comment must be at most "
                    + MAX_COMMENT_LENGTH + " characters");
        }
        return posts.addComment(postId, authorId, text);
    }

    /***
     *
     * @param postId post to delete
     * @param callerId caller user id (must be the post author)
     * @return true if the caller owned the post and it was removed.
     */
    public boolean delete(String postId, String callerId) {
        return posts.deleteIfOwned(postId, callerId);
    }

    private Map<String, Object> toView(Document d, String viewerId) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("post_id", d.getString("_id"));
        String authorId = d.getString("author_id");
        view.put("author_id", authorId);
        users.findById(authorId).ifPresent(profile -> {
            view.put("author_username", profile.get("username"));
            view.put("author_profile_pic", profile.get("profile_pic"));
        });
        view.put("content", d.getString("content"));
        view.put("media_url", d.getString("media_url"));
        view.put("media_type", d.getString("media_type"));
        Document repost = d.get("reposted_from", Document.class);
        if (repost != null) {
            Map<String, Object> rv = new LinkedHashMap<>();
            rv.put("post_id", repost.getString("post_id"));
            rv.put("author_id", repost.getString("author_id"));
            rv.put("author_username", repost.getString("author_username"));
            rv.put("content", repost.getString("content"));
            rv.put("media_url", repost.getString("media_url"));
            rv.put("media_type", repost.getString("media_type"));
            view.put("reposted_from", rv);
        }
        Object createdAt = d.get("created_at");
        view.put("created_at", createdAt instanceof Number n ? n.longValue() : createdAt);
        List<String> likes = d.getList("likes", String.class);
        view.put("like_count", likes == null ? 0 : likes.size());
        view.put("liked_by_me", likes != null && likes.contains(viewerId));
        List<Document> comments = d.getList("comments", Document.class);
        view.put("comment_count", comments == null ? 0 : comments.size());
        return view;
    }
}
