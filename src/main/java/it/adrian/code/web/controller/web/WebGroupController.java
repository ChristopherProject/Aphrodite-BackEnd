package it.adrian.code.web.controller.web;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.GroupService;
import it.adrian.code.service.RoomContentService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Browser-facing group endpoints. Mirrors {@code /api/groups/*} for the JSP UI
 * (cookie auth, AJAX). The view at {@code /groups} lists the caller's groups
 * + a button to create a new group / channel.
 */
@Controller
@RequiredArgsConstructor
public class WebGroupController {

    private final GroupService groups;
    private final RoomContentService content;
    private final ChatEnvelopeService envelopes;

    /***
     *
     * @param caller authenticated user
     * @param model view model
     * @return the groups view.
     */
    @GetMapping("/groups")
    public String view(@AuthUser AuthenticatedUser caller, Model model) {
        model.addAttribute("groups", groups.directory(caller.userId(), false));
        model.addAttribute("kind", "group");
        return "groups";
    }

    /***
     *
     * @param caller authenticated user
     * @param model view model
     * @return the channels view (only is_channel=true entries).
     */
    @GetMapping("/channels")
    public String channelsView(@AuthUser AuthenticatedUser caller, Model model) {
        model.addAttribute("groups", groups.directory(caller.userId(), true));
        model.addAttribute("kind", "channel");
        return "channels";
    }

    @GetMapping("/web/groups")
    @ResponseBody
    public List<Document> directory(@AuthUser AuthenticatedUser caller, @RequestParam boolean channel) {
        return groups.directory(caller.userId(), channel);
    }

    @DeleteMapping("/web/groups/{groupId}/membership")
    @ResponseBody
    public Map<String, Object> leave(@AuthUser AuthenticatedUser caller, @PathVariable String groupId,
                                     @RequestParam(required = false) String successor) {
        groups.leave(caller.userId(), groupId, successor);
        return Map.of("ok", true);
    }

    /***
     *
     * @param caller authenticated user (becomes the owner)
     * @param name display name
     * @param description optional description
     * @param channel true for broadcast, false for group
     * @return {@code {ok, group_id}}.
     */
    @PostMapping("/web/groups")
    @ResponseBody
    public Map<String, Object> create(@AuthUser AuthenticatedUser caller,
                                      @RequestParam String name,
                                      @RequestParam(value = "description", required = false) String description,
                                      @RequestParam(value = "is_channel", defaultValue = "false") boolean channel) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", true);
        r.put("group_id", groups.create(caller.userId(), name, description, channel));
        return r;
    }

    /***
     *
     * @param caller authenticated user (must be member)
     * @param groupId group id
     * @return group envelopes and readable legacy or channel entries.
     */
    @GetMapping("/web/groups/{groupId}/messages")
    @ResponseBody
    public List<JsonNode> messages(@AuthUser AuthenticatedUser caller,
                                   @PathVariable String groupId) {
        return groups.conversation(caller.userId(), groupId);
    }

    @GetMapping("/web/groups/{groupId}/history")
    @ResponseBody
    public RoomContentService.History history(@AuthUser AuthenticatedUser caller, @PathVariable String groupId,
                                     @RequestParam(required = false) String before,
                                     @RequestParam(required = false) String beforeId,
                                     @RequestParam(defaultValue = "false") boolean revisions,
                                     @RequestParam(required = false) String messageId) {
        var page = groups.page(caller.userId(), groupId, before, beforeId, revisions, messageId);
        return content.decorate(caller.userId(), groupId, page, revisions);
    }

    @GetMapping("/web/groups/{groupId}/members")
    @ResponseBody
    public List<GroupService.Member> members(@AuthUser AuthenticatedUser caller, @PathVariable String groupId) {
        return groups.members(caller.userId(), groupId);
    }

    /***
     *
     * @param caller authenticated user (must be writer)
     * @param groupId group id
     * @param message encrypted group envelope or channel body
     * @param mentions member IDs to notify for an encrypted message
     * @return success flag.
     */
    @PostMapping("/web/groups/{groupId}/send")
    @ResponseBody
    public Map<String, Object> send(@AuthUser AuthenticatedUser caller,
                                    @PathVariable String groupId,
                                    @RequestParam String message,
                                    @RequestParam(required = false) String replyTo,
                                    @RequestParam(required = false) List<String> mentions) {
        envelopes.requireGroup(caller.userId(), groupId, message);
        return Map.of("ok", true, "message_id", content.send(caller.userId(), groupId, message, replyTo, mentions));
    }

    /***
     *
     * @param caller authenticated user (must be owner)
     * @param groupId group id
     * @param userId user to add
     * @return success flag.
     */
    @PostMapping("/web/groups/{groupId}/members/{userId}")
    @ResponseBody
    public Map<String, Object> addMember(@AuthUser AuthenticatedUser caller,
                                         @PathVariable String groupId,
                                         @PathVariable String userId) {
        groups.addMember(caller.userId(), groupId, userId);
        return Map.of("ok", true);
    }

    /***
     *
     * @param caller authenticated user (must be owner)
     * @param groupId group id
     * @param userId user to remove
     * @return success flag.
     */
    @DeleteMapping("/web/groups/{groupId}/members/{userId}")
    @ResponseBody
    public Map<String, Object> removeMember(@AuthUser AuthenticatedUser caller,
                                            @PathVariable String groupId,
                                            @PathVariable String userId) {
        groups.removeMember(caller.userId(), groupId, userId);
        return Map.of("ok", true);
    }

    /***
     *
     * @param caller authenticated user (must be owner)
     * @param groupId group id
     * @param userId user to grant write to
     * @return success flag.
     */
    @PostMapping("/web/groups/{groupId}/writers/{userId}")
    @ResponseBody
    public Map<String, Object> grantWrite(@AuthUser AuthenticatedUser caller,
                                          @PathVariable String groupId,
                                          @PathVariable String userId) {
        groups.setWriter(caller.userId(), groupId, userId, true);
        return Map.of("ok", true);
    }

    /***
     *
     * @param caller authenticated user (must be owner)
     * @param groupId group id
     * @param userId user to revoke write from
     * @return success flag.
     */
    @DeleteMapping("/web/groups/{groupId}/writers/{userId}")
    @ResponseBody
    public Map<String, Object> revokeWrite(@AuthUser AuthenticatedUser caller,
                                           @PathVariable String groupId,
                                           @PathVariable String userId) {
        groups.setWriter(caller.userId(), groupId, userId, false);
        return Map.of("ok", true);
    }
}
