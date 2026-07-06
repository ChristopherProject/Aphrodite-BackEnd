package it.adrian.code.web.controller.api;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.service.AdminService;
import it.adrian.code.service.OperationalSecurityService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * REST surface of the admin panel. Every endpoint enforces the admin role via
 * {@link AdminService#requireAdmin(AuthenticatedUser)}.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService admin;
    private final OperationalSecurityService operationalSecurity;

    /***
     *
     * @param caller authenticated administrator
     * @return summary view of every account.
     */
    @GetMapping("/users")
    public ResponseEntity<List<Map<String, Object>>> listUsers(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok(admin.listUsers(caller));
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target user id to ban
     * @return success acknowledgement.
     */
    @PostMapping("/ban/{userId}")
    public ResponseEntity<Map<String, Object>> ban(@AuthUser AuthenticatedUser caller,
                                                   @PathVariable String userId) {
        admin.ban(caller, userId);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", "user banned");
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target user id to unban
     * @return success acknowledgement.
     */
    @PostMapping("/unban/{userId}")
    public ResponseEntity<Map<String, Object>> unban(@AuthUser AuthenticatedUser caller,
                                                     @PathVariable String userId) {
        admin.unban(caller, userId);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", "user unbanned");
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated administrator
     * @param userId target user id
     * @param permissions comma-separated restriction tokens (story / post /
     *                    media / message / call); empty string clears all
     * @return success acknowledgement.
     */
    @PostMapping("/restrict/{userId}")
    public ResponseEntity<Map<String, Object>> restrict(@AuthUser AuthenticatedUser caller,
                                                        @PathVariable String userId,
                                                        @RequestParam(value = "permissions", required = false) String permissions) {
        List<String> list = (permissions == null || permissions.isBlank())
                ? Collections.emptyList()
                : Arrays.stream(permissions.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        admin.setRestrictions(caller, userId, list);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", "restrictions updated");
        return ResponseEntity.ok(r);
    }

    /***
     *
     * @param caller authenticated administrator (audit-logged on access)
     * @param userId target user id whose 360° view to fetch
     * @return profile, friends, enemies, restrictions for the user.
     */
    @GetMapping("/inspect/{userId}")
    public ResponseEntity<Map<String, Object>> inspect(@AuthUser AuthenticatedUser caller,
                                                       @PathVariable String userId) {
        return ResponseEntity.ok(admin.ghostInspect(caller, userId));
    }

    /***
     *
     * @param caller authenticated administrator (audit-logged on access)
     * @param userId one side of the conversation
     * @param peerId the other side
     * @return the full conversation between the two users.
     */
    @GetMapping("/inspect/{userId}/conversation/{peerId}")
    public ResponseEntity<List<JsonNode>> conversation(@AuthUser AuthenticatedUser caller,
                                                       @PathVariable String userId,
                                                       @PathVariable String peerId) {
        return ResponseEntity.ok(admin.ghostConversation(caller, userId, peerId));
    }

    /***
     * Read-only TLS/secret rotation posture for operators (no secret values).
     */
    @GetMapping("/security/rotation-status")
    public ResponseEntity<Map<String, Object>> rotationStatus(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok(operationalSecurity.rotationStatus(caller));
    }
}
