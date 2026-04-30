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
}
