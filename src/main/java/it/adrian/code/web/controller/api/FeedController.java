package it.adrian.code.web.controller.api;

import it.adrian.code.service.FeedService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Instagram/Twitter-style feed endpoints — create posts, lazy-load timeline,
 * like/unlike, comment, delete own posts.
 */
@RestController
@RequestMapping("/api/feed")
@RequiredArgsConstructor
public class FeedController {

    private final FeedService feed;

    /***
     *
     * @param caller authenticated user (the author)
     * @param content post text body (may be empty when posting media-only)
     * @param mediaFile optional uploaded media file
     * @return {@code {post_id}} of the new post.
     */
    @PostMapping(consumes = {"multipart/form-data"})
    public ResponseEntity<Map<String, Object>> create(@AuthUser AuthenticatedUser caller,
                                                      @RequestPart(value = "content", required = false) String content,
                                                      @RequestPart(value = "media", required = false) MultipartFile mediaFile) throws IOException {
        String postId = feed.create(
                caller.userId(),
                content,
                mediaFile != null && !mediaFile.isEmpty() ? mediaFile.getInputStream() : null,
                mediaFile != null && !mediaFile.isEmpty() ? mediaFile.getContentType() : null
        );
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("post_id", postId);
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (used to compute liked-by-me)
     * @param cursor optional timestamp returned by a previous page
     * @param cursorId optional post id returned with that timestamp
     * @param limit page size (clamped server-side)
     * @return {@code {items, nextCursor, nextCursorId}} ordered by most recent first.
     */
    @io.swagger.v3.oas.annotations.Operation(summary = "Read the feed",
            description = "Pass nextCursor and nextCursorId together as cursor and cursorId. Both are null on the last page.")
    @GetMapping
    public ResponseEntity<Map<String, Object>> page(@AuthUser AuthenticatedUser caller,
                                                    @RequestParam(value = "cursor", required = false) Long cursor,
                                                    @RequestParam(value = "cursorId", required = false) String cursorId,
                                                    @RequestParam(value = "limit", required = false) Integer limit) {
        return ResponseEntity.ok(feed.page(caller.userId(), null, cursor, cursorId, limit));
    }

    /***
     *
     * @param caller authenticated user
     * @param authorId author user id whose posts to load
     * @param cursor optional timestamp returned by a previous page
     * @param cursorId optional post id returned with that timestamp
     * @param limit page size
     * @return cursor-paginated posts of that author.
     */
    @GetMapping("/by/{authorId}")
    public ResponseEntity<Map<String, Object>> pageByAuthor(@AuthUser AuthenticatedUser caller,
                                                            @PathVariable String authorId,
                                                            @RequestParam(value = "cursor", required = false) Long cursor,
                                                            @RequestParam(value = "cursorId", required = false) String cursorId,
                                                            @RequestParam(value = "limit", required = false) Integer limit) {
        return ResponseEntity.ok(feed.page(caller.userId(), authorId, cursor, cursorId, limit));
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Read comments newest first",
            description = "Pass nextBefore as before for the next page. The default limit is 20 and the maximum is 50.")
    @GetMapping("/{postId}/comments")
    public ResponseEntity<FeedService.CommentsPage> comments(@AuthUser AuthenticatedUser caller,
            @PathVariable String postId, @RequestParam(required = false) Integer before,
            @RequestParam(required = false) Integer limit) {
        return ResponseEntity.ok(feed.comments(caller.userId(), postId, before, limit));
    }

    /***
     *
     * @param caller authenticated user
     * @param postId post being liked
     * @return success/error message.
     */
    @PostMapping("/{postId}/like")
    public ResponseEntity<Map<String, Object>> like(@AuthUser AuthenticatedUser caller,
                                                    @PathVariable String postId) {
        Map<String, Object> response = new LinkedHashMap<>();
        if (feed.like(postId, caller.userId())) response.put("success", "liked");
        else response.put("error", "post not found or already liked");
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user
     * @param postId post being unliked
     * @return success message (idempotent).
     */
    @DeleteMapping("/{postId}/like")
    public ResponseEntity<Map<String, Object>> unlike(@AuthUser AuthenticatedUser caller,
                                                      @PathVariable String postId) {
        feed.unlike(postId, caller.userId());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", "unliked");
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (the comment author)
     * @param postId target post id
     * @param text comment body (form param)
     * @return {@code {comment_id}} of the new comment.
     * @throws ApiException 404 when the post does not exist.
     */
    @PostMapping("/{postId}/comment")
    public ResponseEntity<Map<String, Object>> comment(@AuthUser AuthenticatedUser caller,
                                                       @PathVariable String postId,
                                                       @RequestParam("text") String text) {
        String commentId = feed.comment(postId, caller.userId(), text)
                .orElseThrow(() -> ApiException.notFound("post not found"));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("comment_id", commentId);
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (must be the post author)
     * @param postId post id to delete
     * @return success/error message.
     */
    @DeleteMapping("/{postId}")
    public ResponseEntity<Map<String, Object>> delete(@AuthUser AuthenticatedUser caller,
                                                      @PathVariable String postId) {
        Map<String, Object> response = new LinkedHashMap<>();
        if (feed.delete(postId, caller.userId())) response.put("success", "post deleted");
        else response.put("error", "post not found or not yours");
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param caller authenticated user (the reposter)
     * @param postId original post id being reposted
     * @return {@code {post_id}} of the new repost.
     */
    @PostMapping("/{postId}/repost")
    public ResponseEntity<Map<String, Object>> repost(@AuthUser AuthenticatedUser caller,
                                                      @PathVariable String postId) {
        Map<String, Object> response = new LinkedHashMap<>();
        feed.repost(caller.userId(), postId).ifPresentOrElse(
                id -> response.put("post_id", id),
                () -> response.put("error", "original post not found")
        );
        return ResponseEntity.ok(response);
    }
}
