package it.adrian.code.web.controller.web;

import it.adrian.code.service.FeedService;
import it.adrian.code.service.UserService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Browser-facing feed endpoints. The {@code /feed} page is server-rendered;
 * the timeline is lazy-loaded by feed.js via {@code /web/feed/page} as the
 * sentinel scrolls into view.
 */
@Controller
@RequiredArgsConstructor
public class WebFeedController {

    private final FeedService feed;
    private final UserService users;

    /***
     *
     * @param caller authenticated user
     * @param model view model
     * @return the feed view name.
     */
    @GetMapping("/feed")
    public String feedView(@AuthUser AuthenticatedUser caller, Model model) {
        model.addAttribute("me", users.me(caller.username()));
        return "feed";
    }

    /***
     *
     * @param caller authenticated user
     * @param cursor optional timestamp returned by the previous page
     * @param cursorId optional post id returned with that timestamp
     * @param limit page size
     * @return {@code {items, nextCursor, nextCursorId}} for the lazy-loaded timeline.
     */
    @GetMapping("/web/feed/page")
    @ResponseBody
    public Map<String, Object> page(@AuthUser AuthenticatedUser caller,
                                    @RequestParam(value = "cursor", required = false) Long cursor,
                                    @RequestParam(value = "cursorId", required = false) String cursorId,
                                    @RequestParam(value = "limit", required = false) Integer limit) {
        return feed.page(caller.userId(), null, cursor, cursorId, limit);
    }

    @GetMapping("/web/feed/{postId}/comments")
    @ResponseBody
    public FeedService.CommentsPage comments(@AuthUser AuthenticatedUser caller,
            @PathVariable String postId, @RequestParam(required = false) Integer before,
            @RequestParam(required = false) Integer limit) {
        return feed.comments(caller.userId(), postId, before, limit);
    }

    /***
     *
     * @param caller authenticated user
     * @param content optional text body
     * @param mediaFile optional uploaded media
     * @return {@code {post_id}} of the new post.
     */
    @PostMapping("/web/feed/post")
    @ResponseBody
    public Map<String, Object> create(@AuthUser AuthenticatedUser caller,
                                      @RequestParam(value = "content", required = false) String content,
                                      @RequestParam(value = "media", required = false) MultipartFile mediaFile) throws IOException {
        String postId = feed.create(
                caller.userId(),
                content,
                mediaFile != null && !mediaFile.isEmpty() ? mediaFile.getInputStream() : null,
                mediaFile != null && !mediaFile.isEmpty() ? mediaFile.getContentType() : null
        );
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("post_id", postId);
        return response;
    }

    /***
     *
     * @param caller authenticated user
     * @param postId post being liked
     * @return success flag.
     */
    @PostMapping("/web/feed/{postId}/like")
    @ResponseBody
    public Map<String, Object> like(@AuthUser AuthenticatedUser caller,
                                    @PathVariable String postId) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", feed.like(postId, caller.userId()));
        return response;
    }

    /***
     *
     * @param caller authenticated user
     * @param postId post being unliked
     * @return success flag (idempotent).
     */
    @DeleteMapping("/web/feed/{postId}/like")
    @ResponseBody
    public Map<String, Object> unlike(@AuthUser AuthenticatedUser caller,
                                      @PathVariable String postId) {
        feed.unlike(postId, caller.userId());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", true);
        return response;
    }

    /***
     *
     * @param caller authenticated user
     * @param postId target post id
     * @param text comment body
     * @return {@code {comment_id}} or null when the post is missing.
     */
    @PostMapping("/web/feed/{postId}/comment")
    @ResponseBody
    public Map<String, Object> comment(@AuthUser AuthenticatedUser caller,
                                       @PathVariable String postId,
                                       @RequestParam("text") String text) {
        Map<String, Object> response = new LinkedHashMap<>();
        feed.comment(postId, caller.userId(), text)
                .ifPresentOrElse(id -> response.put("comment_id", id),
                        () -> response.put("error", "post not found"));
        return response;
    }

    /***
     *
     * @param caller authenticated user (must own the post)
     * @param postId post id to delete
     * @return success flag.
     */
    @DeleteMapping("/web/feed/{postId}")
    @ResponseBody
    public Map<String, Object> delete(@AuthUser AuthenticatedUser caller,
                                      @PathVariable String postId) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("ok", feed.delete(postId, caller.userId()));
        return response;
    }

    /***
     *
     * @param caller authenticated user (the reposter)
     * @param postId original post id being reposted
     * @return {@code {ok, post_id}} of the new repost.
     */
    @PostMapping("/web/feed/{postId}/repost")
    @ResponseBody
    public Map<String, Object> repost(@AuthUser AuthenticatedUser caller,
                                      @PathVariable String postId) {
        Map<String, Object> response = new LinkedHashMap<>();
        feed.repost(caller.userId(), postId).ifPresentOrElse(
                id -> { response.put("ok", true); response.put("post_id", id); },
                () -> response.put("ok", false)
        );
        return response;
    }
}
