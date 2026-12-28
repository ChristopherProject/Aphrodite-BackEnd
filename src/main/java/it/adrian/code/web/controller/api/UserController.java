package it.adrian.code.web.controller.api;

import it.adrian.code.service.UserService;
import it.adrian.code.service.RefreshTokenService;
import it.adrian.code.web.dto.ChangePasswordRequest;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Account self-service endpoints (own profile, password rotation, peer
 * presence).
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class UserController {

    private final UserService users;
    private final RefreshTokenService sessions;

    /***
     *
     * @param caller authenticated user (resolved from JWT)
     * @return {@code {user_id, phone_number}} for the caller.
     */
    @GetMapping("/getMe")
    public ResponseEntity<Map<String, Object>> getMe(@AuthUser AuthenticatedUser caller) {
        return ResponseEntity.ok(users.me(caller.username()));
    }

    /***
     *
     * @param caller requesting user
     * @param userId target user id whose presence to fetch
     * @return {@code {is_online, last_seen}}.
     * @throws ApiException 404 when the target user does not exist.
     */
    @GetMapping("/getUserStatus")
    public ResponseEntity<Map<String, Object>> getStatus(@AuthUser AuthenticatedUser caller,
                                                         @RequestParam("user_id") String userId) {
        return ResponseEntity.ok(users.getStatus(userId, caller.userId())
                .orElseThrow(() -> ApiException.notFound("user not found invalid user_id")));
    }

    /***
     *
     * @param caller authenticated user
     * @param body current_password + new_password (length-validated)
     * @return success or error message in the original wire shape.
     */
    @PostMapping("/changePassword")
    public ResponseEntity<Map<String, Object>> changePassword(@AuthUser AuthenticatedUser caller,
                                                              @Valid @RequestBody ChangePasswordRequest body) {
        boolean ok = users.changePassword(caller.username(), body.current_password(), body.new_password());
        Map<String, Object> response = new LinkedHashMap<>();
        if (ok) {
            sessions.revokeAllForUser(caller.userId());
            response.put("success", "password was changed for account " + caller.username());
        } else {
            response.put("error", "invalid current password or user not found");
        }
        return ResponseEntity.ok(response);
    }
}
