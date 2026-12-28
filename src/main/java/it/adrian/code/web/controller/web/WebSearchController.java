package it.adrian.code.web.controller.web;

import it.adrian.code.service.SocialService;
import it.adrian.code.service.UserService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;
import java.util.Map;

/**
 * Browser-facing user search. Returns either a single match (by username) or
 * an empty list — full-text search is not implemented at the storage layer.
 */
@Controller
@RequiredArgsConstructor
public class WebSearchController {

    private final UserService users;
    private final SocialService social;

    /***
     *
     * @param caller authenticated user (auth gate)
     * @param query search term (currently matched as exact username)
     * @return zero-or-one element list with the matching public profile.
     */
    @GetMapping("/web/search")
    @ResponseBody
    public List<Map<String, Object>> search(@AuthUser AuthenticatedUser caller,
                                            @RequestParam("q") String query) {
        if (query.isBlank()) return List.of();
        return users.search(caller.userId(), query.strip()).filter(user -> {
            String id = (String) user.get("user_id");
            return !caller.userId().equals(id) && !social.eitherBlocked(caller.userId(), id);
        }).stream().toList();
    }
}
