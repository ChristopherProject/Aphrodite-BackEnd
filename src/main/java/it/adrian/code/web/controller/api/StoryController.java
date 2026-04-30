package it.adrian.code.web.controller.api;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.service.StoryService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stories (24h ephemeral media) — create from a binary upload, list active
 * stories visible to the caller.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class StoryController {

    private final StoryService stories;

    /***
     *
     * @param caller authenticated user (the author)
     * @param contentType HTTP Content-Type (image/* or video/mp4)
     * @param caption optional caption (query param)
     * @param request incoming request whose body is the media binary
     * @return {@code {story_id}} on success.
     */
    @PostMapping("/createStory")
    public ResponseEntity<Map<String, Object>> create(@AuthUser AuthenticatedUser caller,
                                                      @RequestHeader("Content-Type") String contentType,
                                                      @RequestParam(value = "caption", required = false) String caption,
                                                      HttpServletRequest request) throws IOException {
        String storyId = stories.create(request.getInputStream(), caller.userId(), contentType, caption);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("story_id", storyId);
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (the viewer)
     * @param userId target user id whose stories to fetch (query param)
     * @return active stories visible to the viewer.
     */
    @GetMapping("/getStories")
    public ResponseEntity<List<JsonNode>> getStories(@AuthUser AuthenticatedUser caller,
                                                     @RequestParam("user_id") String userId) {
        return ResponseEntity.ok(stories.activeStories(userId, caller.userId()));
    }
}
