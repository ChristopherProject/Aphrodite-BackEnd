package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.StoryRepository;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.util.MediaMagicValidator;
import java.util.ArrayList;
import java.util.List;

/**
 * Stories (24h ephemeral media). Visibility is gated by mutual friendship;
 * the owner can always see their own.
 */
@Service
@RequiredArgsConstructor
public class StoryService {

    private final StoryRepository stories;
    private final StorageService storage;
    private final RestrictionService restrictions;
    private final SocialService social;
    private final MediaService media;
    private final AphroditeProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    /***
     *
     * @param input raw HTTP request body containing the media bytes
     * @param userId author user id
     * @param contentType HTTP Content-Type (image/* or video/mp4)
     * @param caption optional caption
     * @return the new story id.
     */
    public String create(InputStream input, String userId, String contentType, String caption) {
        restrictions.assertAllowed(userId, RestrictionService.RESTRICT_STORY);
        restrictions.assertAllowed(userId, RestrictionService.RESTRICT_MEDIA);
        if (caption != null && caption.length() > 500) {
            throw it.adrian.code.web.exception.ApiException.badRequest("caption too long");
        }
        if (contentType == null || !List.of("image/jpeg", "image/jpg", "image/png", "video/mp4").contains(contentType))
            throw ApiException.badRequest("unsupported story media");
        try {
            int max = 49 * 1024 * 1024;
            byte[] data = input.readNBytes(max + 1);
            if (data.length > max) throw ApiException.badRequest("story too large");
            MediaMagicValidator.assertMatches(data, contentType);
            return stories.upload(userId, data, contentType, caption);
        } catch (java.io.IOException ex) {
            throw ApiException.badRequest("unreadable story");
        }
    }

    /***
     *
     * @param storyId story id to delete
     * @param callerId caller user id (must be the author)
     * @return true on deletion.
     */
    public boolean delete(String storyId, String callerId) {
        return stories.deleteIfOwned(storyId, callerId);
    }

    /***
     *
     * @param ownerId owner user id whose stories we want
     * @param viewerId caller user id (visibility gate)
     * @return active stories visible to the viewer; empty when blocked or
     *         not mutual friends.
     */
    public List<JsonNode> activeStories(String ownerId, String viewerId) {
        if (!ownerId.equals(viewerId)) {
            if (social.eitherBlocked(viewerId, ownerId)) return List.of();
            if (!social.areFriends(ownerId, viewerId)) return List.of();
        }
        List<JsonNode> out = new ArrayList<>();
        for (Document d : stories.activeFor(ownerId, props.getStoryTtlSeconds())) {
            try {
                d.put("media_url", path(d.getString("_id")).replace("/web/", "/api/"));
                out.add(mapper.readTree(d.toJson()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }
    public record Slide(String id, String authorId, String username, String avatar, String url, String type,
                        String caption, long created, long expires) {}

    public List<Slide> shelf(String viewer) {
        var authors = new java.util.HashMap<String, Document>();
        stories.authors(viewer).forEach(row -> authors.put(row.getString("_id"), row));
        long ttl = props.getStoryTtlSeconds();
        return stories.activeFor(authors.keySet(), ttl).stream().map(row -> {
            String id = row.getString("user_id");
            Document user = authors.get(id);
            long created = ((Number) row.get("created_at")).longValue();
            return new Slide(row.getString("_id"), id, user.getString("username"), user.getString("profile_pic"),
                    path(row.getString("_id")), row.getString("media_type"), row.getString("caption"), created, created + ttl);
        }).toList();
    }

    public static String path(String id) { return "/web/stories/" + id + "/media"; }

    public Document visible(String id, String viewer) {
        Document row = stories.findById(id).orElseThrow(() -> ApiException.notFound("story missing"));
        String owner = row.getString("user_id");
        if (row.getBoolean("removed", false) || expiry(row) <= TimeUtil.nowSeconds()
                || (!owner.equals(viewer) && (social.eitherBlocked(viewer, owner) || !social.areFriends(owner, viewer)))) {
            throw ApiException.notFound("story missing");
        }
        return row;
    }

    private long expiry(Document row) {
        return ((Number) row.get("created_at")).longValue() + props.getStoryTtlSeconds();
    }

    public org.springframework.core.io.Resource resource(Document row) {
        String key = row.getString("media_url");
        return key.startsWith("private:") ? stories.resource(key) :
                new org.springframework.core.io.ByteArrayResource(storage.legacyStory(row.getString("user_id"), key));
    }

    public void seen(String id, String user) {
        var row = visible(id, user);
        if (!user.equals(row.getString("user_id"))) stories.seen(id, user, expiry(row));
    }

    public List<String> viewers(String id, String user) {
        var row = visible(id, user);
        if (!user.equals(row.getString("user_id"))) throw ApiException.notFound("story missing");
        return stories.viewers(id, user);
    }

    /** Reads enforce expiry even if storage cleanup is temporarily unavailable. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30000, initialDelay = 15000)
    public void cleanup() {
        for (int i = 0; i < 50; i++) {
            Document row = stories.claimExpired(props.getStoryTtlSeconds());
            if (row == null) return;
            try {
                if (row.getString("media_url").startsWith("private:")) {
                    stories.purgeFile(row.getString("media_url"));
                    stories.finishRemoval(row.getString("_id"));
                } else if (storage.deleteOwned(row.getString("user_id"), row.getString("media_url"))) {
                    stories.finishRemoval(row.getString("_id"));
                }
            } catch (RuntimeException unavailable) {
                org.slf4j.LoggerFactory.getLogger(StoryService.class).warn("Story removal will be retried");
            }
        }
    }
}
