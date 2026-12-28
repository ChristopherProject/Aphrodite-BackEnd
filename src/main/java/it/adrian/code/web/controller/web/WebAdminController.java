package it.adrian.code.web.controller.web;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.service.AdminService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Browser-facing admin panel. The {@code /admin} view is server-rendered with
 * the user list pre-loaded; ban/unban actions go through {@code /web/admin/*}
 * AJAX endpoints. Both layers gate on the admin role.
 */
@Controller
@RequiredArgsConstructor
public class WebAdminController {

    private final AdminService admin;

    /***
     *
     * @param caller authenticated user (must be admin)
     * @param model view model
     * @return the admin view name with the user list.
     */
    @GetMapping("/admin")
    public String adminView(@AuthUser AuthenticatedUser caller, Model model) {
        admin.requireAdmin(caller);
        model.addAttribute("users", admin.listUsers(caller));
        model.addAttribute("inspection", admin.inspectionEnabled());
        model.addAttribute("me", caller);
        return "admin";
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target user id to ban
     * @return success flag for the AJAX caller.
     */
    @PostMapping("/web/admin/ban/{userId}")
    @ResponseBody
    public Map<String, Object> ban(@AuthUser AuthenticatedUser caller,
                                   @PathVariable String userId) {
        admin.ban(caller, userId);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", true);
        return r;
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target user id to unban
     * @return success flag for the AJAX caller.
     */
    @PostMapping("/web/admin/unban/{userId}")
    @ResponseBody
    public Map<String, Object> unban(@AuthUser AuthenticatedUser caller,
                                     @PathVariable String userId) {
        admin.unban(caller, userId);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", true);
        return r;
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target account
     * @param permissions comma-separated tokens (story/post/media/message/call)
     * @return success flag for the AJAX caller.
     */
    @PostMapping("/web/admin/restrict/{userId}")
    @ResponseBody
    public Map<String, Object> restrict(@AuthUser AuthenticatedUser caller,
                                        @PathVariable String userId,
                                        @RequestParam(value = "permissions", required = false) String permissions) {
        List<String> list = (permissions == null || permissions.isBlank())
                ? Collections.emptyList()
                : Arrays.stream(permissions.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        admin.setRestrictions(caller, userId, list);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", true);
        return r;
    }

    /***
     *
     * @param caller authenticated administrator (must be admin)
     * @param userId target user id to ghost-inspect
     * @param model view model
     * @return the inspector view.
     */
    @GetMapping("/admin/inspect/{userId}")
    public String inspectView(@AuthUser AuthenticatedUser caller,
                              @PathVariable String userId,
                              Model model) {
        model.addAttribute("inspect", admin.ghostInspect(caller, userId));
        model.addAttribute("targetUserId", userId);
        return "admin-inspect";
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId one side of the conversation
     * @param peerId the other side
     * @return the conversation as JSON for the inspector page JS.
     */
    @GetMapping("/web/admin/inspect/{userId}/conversation/{peerId}")
    @ResponseBody
    public List<JsonNode> conversation(@AuthUser AuthenticatedUser caller,
                                       @PathVariable String userId,
                                       @PathVariable String peerId) {
        return admin.ghostConversation(caller, userId, peerId);
    }
}
