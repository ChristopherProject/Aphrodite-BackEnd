package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.StoryRepository;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.io.InputStream;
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
        MediaService.StoryUpload uploaded = media.uploadStoryMedia(input, userId, contentType);
        return stories.create(userId, uploaded.mediaUrl(), uploaded.mediaType(), caption);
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
                    row.getString("media_url"), row.getString("media_type"), row.getString("caption"), created, created + ttl);
        }).toList();
    }

    /** Reads enforce expiry even if storage cleanup is temporarily unavailable. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30000, initialDelay = 15000)
    public void cleanup() {
        for (int i = 0; i < 50; i++) {
            Document row = stories.claimExpired(props.getStoryTtlSeconds());
            if (row == null) return;
            try {
                if (storage.deleteOwned(row.getString("user_id"), row.getString("media_url"))) {
                    stories.finishRemoval(row.getString("_id"));
                }
            } catch (RuntimeException unavailable) {
                org.slf4j.LoggerFactory.getLogger(StoryService.class).warn("Story removal will be retried");
            }
        }
    }
}
