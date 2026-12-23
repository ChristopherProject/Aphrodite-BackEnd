package it.adrian.code.web.controller.web;

import it.adrian.code.service.UserService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.Map;

/**
 * Online presence endpoint for the JSP UI: returns the {@code is_online} flag
 * and the {@code last_seen} unix timestamp so the sidebar can render
 * "online" / "last seen X minutes ago" labels (Telegram-style).
 */
@Controller
@RequiredArgsConstructor
public class WebPresenceController {

    private final UserService users;

    @GetMapping("/web/user/statuses")
    @ResponseBody
    public Map<String, Map<String, Object>> statuses(@AuthUser AuthenticatedUser caller) {
        return users.contactStatuses(caller.userId());
    }

    /***
     *
     * @param caller authenticated user (auth gate)
     * @param userId target user id
     * @return {@code {is_online, last_seen}} for the target user.
     * @throws ApiException 404 when the target does not exist.
     */
    @GetMapping("/web/user/{userId}/status")
    @ResponseBody
    public Map<String, Object> status(@AuthUser AuthenticatedUser caller,
                                      @PathVariable String userId) {
        return users.getStatus(userId, caller.userId()).orElseThrow(() -> ApiException.notFound("user not found"));
    }
}
