package it.adrian.code.web.controller.api;

import it.adrian.code.service.AuthService;
import it.adrian.code.service.RegistrationService;
import it.adrian.code.web.dto.LoginRequest;
import it.adrian.code.web.dto.RegisterConfirmRequest;
import it.adrian.code.web.dto.RegisterStartRequest;
import it.adrian.code.web.exception.ApiException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Public auth endpoints: login (issues a JWT) and OTP-gated registration.
 * Both routes are excluded from the JWT filter because the caller has no
 * token yet.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService auth;
    private final RegistrationService registration;

    /***
     *
     * @param body validated login payload (username + password)
     * @return {@code {authToken: ...}} on success.
     * @throws ApiException 401 on bad credentials.
     */
    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@Valid @RequestBody LoginRequest body) {
        String token = auth.login(body.username(), body.password());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("authToken", token);
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param body username + password + country_code + number + email
     * @return {@code {state: pending, challenge_id}} — caller emails the OTP,
     *         then submits it to {@code /register/confirm}.
     */
    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> registerStart(@Valid @RequestBody RegisterStartRequest body) {
        String challenge = registration.start(
                body.username(), body.password(), body.country_code(), body.number(),
                body.email(), it.adrian.code.service.OtpChannel.from(body.channel()));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("state", "pending");
        response.put("challenge_id", challenge);
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param body challenge_id + otp_code
     * @return {@code {state: success, authToken}} when the OTP matches.
     */
    @PostMapping("/register/confirm")
    public ResponseEntity<Map<String, Object>> registerConfirm(@Valid @RequestBody RegisterConfirmRequest body) {
        String token = registration.confirm(body.challenge_id(), body.otp_code());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("state", "success");
        response.put("authToken", token);
        return ResponseEntity.ok(response);
    }
}
