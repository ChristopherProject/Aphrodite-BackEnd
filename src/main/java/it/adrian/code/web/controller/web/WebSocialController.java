package it.adrian.code.web.controller.web;

import it.adrian.code.service.SocialService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Browser-facing friends + enemies management. UI labels say "Blocked" /
 * "Bloccati" / "Заблокирован" depending on the locale; storage stays on the
 * {@code enemies} field.
 */
@Controller
@RequiredArgsConstructor
public class WebSocialController {

    private final SocialService social;

    /***
     *
     * @param caller authenticated user
     * @param model view model
     * @return the enemies (blocked users) view name.
     */
    @GetMapping("/enemies")
    public String enemiesView(@AuthUser AuthenticatedUser caller, Model model) {
        model.addAttribute("enemies", social.blockedOf(caller.userId()));
        return "enemies";
    }

    /***
     *
     * @param caller authenticated user
     * @return public profile of every friend, as JSON for the sidebar.
     */
    @GetMapping("/web/friends")
    @ResponseBody
    public List<Map<String, Object>> friends(@AuthUser AuthenticatedUser caller) {
        return social.friendsOf(caller.userId());
    }

    /***
     *
     * @param caller authenticated user
     * @return public profile of every blocked user, as JSON.
     */
    @GetMapping("/web/enemies")
    @ResponseBody
    public List<Map<String, Object>> enemiesJson(@AuthUser AuthenticatedUser caller) {
        return social.blockedOf(caller.userId());
    }

    /***
     *
     * @param caller authenticated user
     * @param userId target user id to add as friend
     * @return success flag.
     */
    @PostMapping("/web/friends/add/{userId}")
    @ResponseBody
    public Map<String, Object> addFriend(@AuthUser AuthenticatedUser caller,
                                         @PathVariable String userId) {
        boolean added = social.addFriend(caller.userId(), userId);
        return Map.of("ok", added, "mutual", added && social.areFriends(caller.userId(), userId));
    }

    @GetMapping("/web/friends/requests")
    @ResponseBody
    public List<SocialService.ContactRequest> requests(@AuthUser AuthenticatedUser caller) {
        return social.contactRequests(caller.userId());
    }

    @GetMapping("/web/friends/requests/count")
    @ResponseBody
    public Map<String, Integer> requestCount(@AuthUser AuthenticatedUser caller) {
        return Map.of("count", social.contactRequestCount(caller.userId()));
    }

    @PostMapping("/web/friends/requests/{userId}/dismiss")
    @ResponseBody
    public Map<String, Object> dismiss(@AuthUser AuthenticatedUser caller, @PathVariable String userId) {
        social.dismissContact(caller.userId(), userId);
        return ok(true);
    }

    /***
     *
     * @param caller authenticated user
     * @param userId target user id to remove from friends
     * @return success flag (idempotent).
     */
    @PostMapping("/web/friends/remove/{userId}")
    @ResponseBody
    public Map<String, Object> removeFriend(@AuthUser AuthenticatedUser caller,
                                            @PathVariable String userId) {
        social.removeFriend(caller.userId(), userId);
        return ok(true);
    }

    /***
     *
     * @param caller authenticated user
     * @param userId target user id to mark as enemy (block)
     * @return success flag.
     */
    @PostMapping("/web/enemies/add/{userId}")
    @ResponseBody
    public Map<String, Object> addEnemy(@AuthUser AuthenticatedUser caller,
                                        @PathVariable String userId) {
        return ok(social.block(caller.userId(), userId));
    }

    /***
     *
     * @param caller authenticated user
     * @param userId target user id to remove from the enemies list
     * @return success flag (idempotent).
     */
    @PostMapping("/web/enemies/remove/{userId}")
    @ResponseBody
    public Map<String, Object> removeEnemy(@AuthUser AuthenticatedUser caller,
                                           @PathVariable String userId) {
        social.unblock(caller.userId(), userId);
        return ok(true);
    }

    private Map<String, Object> ok(boolean ok) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", ok);
        return r;
    }
}
