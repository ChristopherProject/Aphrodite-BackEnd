package it.adrian.code.web.controller.api;

import it.adrian.code.service.SocialService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Social graph endpoints. Path / JSON shape preserves the original
 * {@code blocked} naming for backward compatibility with existing API
 * clients, even though the storage field is {@code enemies}.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class SocialController {

    private final SocialService social;

    /***
     *
     * @param caller authenticated user
     * @param userId target user id to add as friend
     * @return success/error message.
     */
    @PostMapping("/addFriend")
    public ResponseEntity<Map<String, Object>> addFriend(@AuthUser AuthenticatedUser caller,
                                                         @RequestParam("user_id") String userId) {
        return ResponseEntity.ok(message(social.addFriend(caller.userId(), userId),
                "friend added", "cannot add friend (already friends or invalid user)"));
    }

    /***
     *
     * @param caller authenticated user
     * @param userId target user id to remove from friends
     * @return success message (idempotent).
     */
    @PostMapping("/removeFriend")
    public ResponseEntity<Map<String, Object>> removeFriend(@AuthUser AuthenticatedUser caller,
                                                            @RequestParam("user_id") String userId) {
        social.removeFriend(caller.userId(), userId);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", "friend removed");
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated user
     * @return public profile of every friend.
     */
    @GetMapping("/getFriends")
    public ResponseEntity<List<Map<String, Object>>> getFriends(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok(social.friendsOf(caller.userId()));
    }

    /***
     *
     * @param caller authenticated user
     * @param userId target user id to block (mark as enemy)
     * @return success/error message.
     */
    @PostMapping("/blockUser")
    public ResponseEntity<Map<String, Object>> block(@AuthUser AuthenticatedUser caller,
                                                     @RequestParam("user_id") String userId) {
        return ResponseEntity.ok(message(social.block(caller.userId(), userId),
                "user blocked", "cannot block user"));
    }

    /***
     *
     * @param caller authenticated user
     * @param userId target user id to unblock
     * @return success message (idempotent).
     */
    @PostMapping("/unblockUser")
    public ResponseEntity<Map<String, Object>> unblock(@AuthUser AuthenticatedUser caller,
                                                       @RequestParam("user_id") String userId) {
        social.unblock(caller.userId(), userId);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", "user unblocked");
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated user
     * @return public profile of every blocked user.
     */
    @GetMapping("/getBlockedUsers")
    public ResponseEntity<List<Map<String, Object>>> getBlocked(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok(social.blockedOf(caller.userId()));
    }

    private Map<String, Object> message(boolean ok, String successText, String errorText) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (ok) r.put("success", successText);
        else r.put("error", errorText);
        return r;
    }
}
