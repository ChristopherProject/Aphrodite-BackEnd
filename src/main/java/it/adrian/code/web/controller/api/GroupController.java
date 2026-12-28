package it.adrian.code.web.controller.api;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.service.ChatEnvelopeService;
import it.adrian.code.service.GroupService;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Group + broadcast channel REST endpoints. The owner manages membership and
 * the writer subset; only members can read, only writers can post.
 */
@RestController
@RequestMapping("/api/groups")
@RequiredArgsConstructor
public class GroupController {

    private final GroupService groups;
    private final ChatEnvelopeService envelopes;

    /***
     *
     * @param caller authenticated user (becomes the owner)
     * @param name display name
     * @param description optional description
     * @param channel true for a broadcast channel, false for a chat group
     * @return {@code {group_id}} of the new group.
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@AuthUser AuthenticatedUser caller,
                                                      @RequestParam String name,
                                                      @RequestParam(value = "description", required = false) String description,
                                                      @RequestParam(value = "is_channel", defaultValue = "false") boolean channel) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("group_id", groups.create(caller.userId(), name, description, channel));
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated user
     * @return summary view of every group the caller belongs to.
     */
    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> mine(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok(groups.myGroups(caller.userId()));
    }

    @DeleteMapping("/{groupId}/membership")
    public ResponseEntity<Map<String, Object>> leave(@AuthUser AuthenticatedUser caller, @PathVariable String groupId,
                                                     @RequestParam(required = false) String successor) {
        groups.leave(caller.userId(), groupId, successor);
        return ResponseEntity.ok(Map.of("success", "membership ended"));
    }

    /***
     *
     * @param caller authenticated user
     * @param groupId group id
     * @return group summary view.
     */
    @GetMapping("/{groupId}")
    public ResponseEntity<Map<String, Object>> info(@AuthUser AuthenticatedUser caller,
                                                    @PathVariable String groupId) {
        return ResponseEntity.ok(groups.view(caller.userId(), groupId));
    }

    /***
     *
     * @param caller authenticated user (must be owner)
     * @param groupId group id
     * @param userId user to add as member
     * @return success ack.
     */
    @PostMapping("/{groupId}/members/{userId}")
    public ResponseEntity<Map<String, Object>> addMember(@AuthUser AuthenticatedUser caller,
                                                         @PathVariable String groupId,
                                                         @PathVariable String userId) {
        groups.addMember(caller.userId(), groupId, userId);
        return ResponseEntity.ok(Map.of("success", "member added"));
    }

    /***
     *
     * @param caller authenticated user (must be owner)
     * @param groupId group id
     * @param userId user to remove
     * @return success ack.
     */
    @DeleteMapping("/{groupId}/members/{userId}")
    public ResponseEntity<Map<String, Object>> removeMember(@AuthUser AuthenticatedUser caller,
                                                            @PathVariable String groupId,
                                                            @PathVariable String userId) {
        groups.removeMember(caller.userId(), groupId, userId);
        return ResponseEntity.ok(Map.of("success", "member removed"));
    }

    /***
     *
     * @param caller authenticated user (must be owner)
     * @param groupId group id
     * @param userId user whose write permission to grant
     * @return success ack.
     */
    @PostMapping("/{groupId}/writers/{userId}")
    public ResponseEntity<Map<String, Object>> grantWrite(@AuthUser AuthenticatedUser caller,
                                                          @PathVariable String groupId,
                                                          @PathVariable String userId) {
        groups.setWriter(caller.userId(), groupId, userId, true);
        return ResponseEntity.ok(Map.of("success", "writer granted"));
    }

    /***
     *
     * @param caller authenticated user (must be owner)
     * @param groupId group id
     * @param userId user whose write permission to revoke
     * @return success ack.
     */
    @DeleteMapping("/{groupId}/writers/{userId}")
    public ResponseEntity<Map<String, Object>> revokeWrite(@AuthUser AuthenticatedUser caller,
                                                           @PathVariable String groupId,
                                                           @PathVariable String userId) {
        groups.setWriter(caller.userId(), groupId, userId, false);
        return ResponseEntity.ok(Map.of("success", "writer revoked"));
    }

    /***
     *
     * @param caller authenticated user (must be writer)
     * @param groupId group id
     * @param message encrypted group envelope or channel body
     * @return success / error.
     */
    @PostMapping("/{groupId}/messages")
    public ResponseEntity<Map<String, Object>> send(@AuthUser AuthenticatedUser caller,
                                                    @PathVariable String groupId,
                                                    @RequestParam String message) {
        envelopes.requireGroup(caller.userId(), groupId, message);
        Map<String, Object> r = new LinkedHashMap<>();
        groups.send(caller.userId(), groupId, message).ifPresentOrElse(
                id -> { r.put("success", "message posted"); r.put("message_id", id); },
                () -> r.put("error", "cannot post (not member, channel writer, or restricted)")
        );
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated user (must be member)
     * @param groupId group id
     * @return group envelopes and readable legacy or channel entries.
     */
    @GetMapping("/{groupId}/messages")
    public ResponseEntity<List<JsonNode>> messages(@AuthUser AuthenticatedUser caller,
                                                   @PathVariable String groupId) {
        return ResponseEntity.ok(groups.conversation(caller.userId(), groupId));
    }
}
