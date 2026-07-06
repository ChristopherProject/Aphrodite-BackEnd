package it.adrian.code.web.controller.api;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.service.AuthService;
import it.adrian.code.service.AuthTokens;
import it.adrian.code.service.ChainKeyRatchetService;
import it.adrian.code.service.OtpChannel;
import it.adrian.code.service.QrLoginService;
import it.adrian.code.service.RefreshTokenService;
import it.adrian.code.service.RegistrationService;
import it.adrian.code.service.JwtService;
import it.adrian.code.service.TwoFactorService;
import it.adrian.code.web.dto.LoginRequest;
import it.adrian.code.web.dto.RegisterConfirmRequest;
import it.adrian.code.web.dto.RegisterStartRequest;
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
 * Public auth endpoints: password login (with optional 2FA branch), OTP-gated
 * registration, refresh-token rotation, QR passwordless login. All routes here
 * are excluded from the JWT filter (the caller has no token yet, except where
 * an authenticated peer approves the QR challenge).
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService auth;
    private final RegistrationService registration;
    private final RefreshTokenService refreshTokens;
    private final TwoFactorService twoFactor;
    private final QrLoginService qrLogin;
    private final ChainKeyRatchetService chainRatchet;
    private final AphroditeProperties props;
    private final JwtService jwt;

    /***
     *
     * @param body validated login payload (username + password)
     * @return either {@code {state:"ok", authToken, refreshToken}} when 2FA
     *         is off, or {@code {state:"2fa_required", challenge_id}} when on.
     */
    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@Valid @RequestBody LoginRequest body) {
        Map<String, Object> result = auth.login(body.username(), body.password());
        enrichWithChainIfOk(result);
        return ResponseEntity.ok(result);
    }

    /***
     *
     * @param body {@code {challenge_id, otp_code}} from the previous /login step
     * @return {@code {authToken, refreshToken}} on successful 2FA redeem.
     */
    @PostMapping("/login/2fa")
    public ResponseEntity<Map<String, Object>> loginTwoFactor(@RequestBody Map<String, String> body) {
        String challengeId = body.get("challenge_id");
        String otp = body.get("otp_code");
        if (challengeId == null || otp == null) throw ApiException.badRequest("challenge_id and otp_code required");
        AuthTokens tokens = twoFactor.redeemChallenge(challengeId, otp);
        return ResponseEntity.ok(tokenResponseWithChain(tokens));
    }

    /***
     *
     * @param body username + password + country_code + number + email + channel
     * @return {@code {state:"pending", challenge_id}} — caller submits the OTP
     *         to {@code /register/confirm}.
     */
    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> registerStart(@Valid @RequestBody RegisterStartRequest body) {
        String challenge = registration.start(
                body.username(), body.password(), body.country_code(), body.number(),
                body.email(), OtpChannel.from(body.channel()));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("state", "pending");
        response.put("challenge_id", challenge);
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param body challenge_id + otp_code
     * @return {@code {state:"success", authToken, refreshToken}} on confirm.
     */
    @PostMapping("/register/confirm")
    public ResponseEntity<Map<String, Object>> registerConfirm(@Valid @RequestBody RegisterConfirmRequest body) {
        AuthTokens tokens = registration.confirm(body.challenge_id(), body.otp_code());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("state", "success");
        response.putAll(tokenResponseWithChain(tokens));
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param body {@code {refreshToken}}
     * @return rotated {@code {authToken, refreshToken}}.
     */
    @PostMapping("/auth/refresh")
    public ResponseEntity<Map<String, Object>> refresh(@RequestBody Map<String, String> body) {
        String refresh = body.get("refreshToken");
        if (refresh == null || refresh.isBlank()) throw ApiException.badRequest("refreshToken required");
        return ResponseEntity.ok(tokenResponseWithChain(refreshTokens.rotate(refresh)));
    }

    /***
     *
     * @param caller authenticated user (JWT already verified)
     * @return one-time {@code chainKeyId + chainKey + chainIndex} bootstrap.
     */
    @PostMapping("/auth/chain/bootstrap")
    public ResponseEntity<Map<String, Object>> chainBootstrap(@AuthUser AuthenticatedUser caller) {
        if (!props.getChainRatchet().isEnabled()) {
            throw ApiException.badRequest("chain ratchet is disabled");
        }
        return ResponseEntity.ok(chainRatchet.bootstrapResponse(chainRatchet.bootstrap(caller.userId())));
    }

    /***
     *
     * @param caller authenticated user
     * @param body   optional {@code {chainKeyId}} to invalidate one chain;
     *               omit to invalidate every chain for this user
     * @return success ack.
     */
    @PostMapping("/auth/chain/invalidate")
    public ResponseEntity<Map<String, Object>> chainInvalidate(@AuthUser AuthenticatedUser caller,
                                                                 @RequestBody(required = false) Map<String, String> body) {
        String keyId = body == null ? null : body.get("chainKeyId");
        if (keyId != null && !keyId.isBlank()) {
            chainRatchet.invalidate(keyId);
        } else {
            chainRatchet.invalidateAllForUser(caller.userId());
        }
        return ResponseEntity.ok(Map.of("success", true));
    }

    /***
     *
     * @return {@code {challenge_id, nonce, payload, ttl_seconds}} for the
     *         originating device to render as a QR.
     */
    @PostMapping("/auth/qr/start")
    public ResponseEntity<Map<String, Object>> qrStart() {
        return ResponseEntity.ok(qrLogin.start());
    }

    /***
     *
     * @param caller authenticated user approving the login
     * @param body {@code {challenge_id, nonce}} taken from the QR
     * @return success ack.
     */
    @PostMapping("/auth/qr/approve")
    public ResponseEntity<Map<String, Object>> qrApprove(@AuthUser AuthenticatedUser caller,
                                                         @RequestBody Map<String, String> body) {
        String id = body.get("challenge_id");
        String nonce = body.get("nonce");
        if (id == null || nonce == null) throw ApiException.badRequest("challenge_id and nonce required");
        qrLogin.approve(id, nonce, caller.userId());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", "approved");
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param challengeId challenge id from {@code /qr/start}
     * @return {@code {status:"pending"|"approved"|"expired", [authToken,
     *         refreshToken]}}. The {@code approved} branch is single-use:
     *         subsequent polls return {@code expired}.
     */
    @GetMapping("/auth/qr/status")
    public ResponseEntity<Map<String, Object>> qrStatus(@RequestParam("challenge_id") String challengeId) {
        return ResponseEntity.ok(qrLogin.status(challengeId));
    }

    private Map<String, Object> tokenResponse(AuthTokens tokens) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("authToken", tokens.authToken());
        response.put("refreshToken", tokens.refreshToken());
        return response;
    }

    private Map<String, Object> tokenResponseWithChain(AuthTokens tokens) {
        Map<String, Object> response = tokenResponse(tokens);
        if (!props.getChainRatchet().isEnabled()) return response;
        jwt.extractSerial(tokens.authToken())
                .ifPresent(userId -> response.putAll(chainRatchet.bootstrapResponse(chainRatchet.bootstrap(userId))));
        return response;
    }

    private void enrichWithChainIfOk(Map<String, Object> loginResult) {
        if (!props.getChainRatchet().isEnabled()) return;
        if (!"ok".equals(loginResult.get("state"))) return;
        Object token = loginResult.get("authToken");
        if (!(token instanceof String authToken)) return;
        jwt.extractSerial(authToken)
                .ifPresent(userId -> loginResult.putAll(chainRatchet.bootstrapResponse(chainRatchet.bootstrap(userId))));
    }
}
