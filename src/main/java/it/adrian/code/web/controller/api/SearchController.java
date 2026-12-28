package it.adrian.code.web.controller.api;

import it.adrian.code.service.UserService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * User lookup endpoints (by id and by username). Both require an authenticated
 * caller — the response only contains public profile fields.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class SearchController {

    private final UserService users;

    /***
     *
     * @param caller authenticated user (auth gate)
     * @param userId target user id
     * @return {@code {user_id, username, biography, profile_pic}}.
     * @throws ApiException 404 when the user does not exist.
     */
    @GetMapping("/getUserById")
    public ResponseEntity<Map<String, Object>> findById(@AuthUser AuthenticatedUser caller,
                                                        @RequestParam("user_id") String userId) {
        return ResponseEntity.ok(users.searchById(caller.userId(), userId)
                .orElseThrow(() -> ApiException.notFound("user not found invalid user_id")));
    }

    /***
     *
     * @param caller authenticated user (auth gate)
     * @param username target username
     * @return discoverable public profile.
     * @throws ApiException 404 when the user does not exist.
     */
    @GetMapping("/getUserByName")
    public ResponseEntity<Map<String, Object>> findByName(@AuthUser AuthenticatedUser caller,
                                                          @RequestParam("username") String username) {
        return ResponseEntity.ok(users.search(caller.userId(), username)
                .orElseThrow(() -> ApiException.notFound("user not found invalid username")));
    }
}
