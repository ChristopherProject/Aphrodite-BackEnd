package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Password authentication entry point. On a valid password it either issues
 * tokens directly or, when the user opted into 2FA, returns a challenge to be
 * redeemed at {@code /api/login/2fa}. Registration moved to
 * {@link RegistrationService} (OTP-gated 2-step).
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository users;
    private final PasswordService passwords;
    private final TwoFactorService twoFactor;
    private final RefreshTokenService refreshTokens;
    private final RateLimiter rateLimiter;
    private final AphroditeProperties props;

    /***
     *
     * @param username account username
     * @param password plaintext password
     * @return either {@code {state:"ok", authToken, refreshToken}} or
     *         {@code {state:"2fa_required", challenge_id}} when the user has
     *         enabled the second factor.
     * @throws ApiException 401 on bad credentials or banned account.
     */
    public Map<String, Object> login(String username, String password) {
        String rateKey = "login:" + username;
        AphroditeProperties.RateLimit limits = props.getRateLimit();
        if (!rateLimiter.tryAcquire(rateKey, limits.getLoginMaxAttempts(), limits.getLoginWindowMs())) {
            throw ApiException.tooMany("too many login attempts, try again later");
        }
        Document user = users.findByUsername(username)
                .orElseThrow(() -> ApiException.unauthorized("user isn't present in database"));
        if (Boolean.TRUE.equals(user.getBoolean("banned")) || user.containsKey("deleting")) {
            throw ApiException.unauthorized("account banned");
        }
        users.ensureRole(username);
        String role = Optional.ofNullable(user.getString("role")).orElse("user");
        if (!role.equalsIgnoreCase("user") && !role.equalsIgnoreCase("admin")) {
            throw ApiException.internal("invalid role");
        }
        String storedHash = user.getString("hash_password");
        if (!passwords.verify(password, storedHash)) {
            throw ApiException.unauthorized("401 Unauthorized");
        }
        rateLimiter.reset(rateKey);
        // Lazy migration: a successful verify against a legacy SHA-256 hash is
        // our only chance to upgrade — we have the plaintext here and won't see
        // it again until the next login.
        if (passwords.isLegacyHash(storedHash)) {
            storedHash = passwords.hash(password);
            users.updatePassword(username, storedHash);
            user.put("hash_password", storedHash);
        }
        return afterPrimaryProof(user);
    }

    /** Both password and verified passkey sign-in honor the active second factor. */
    Map<String, Object> afterPrimaryProof(Document user) {
        String userId = user.getString("_id");
        String username = user.getString("username");
        String role = user.get("role", "user");
        if (user.getBoolean("banned", false) || user.containsKey("deleting")
                || !"user".equalsIgnoreCase(role) && !"admin".equalsIgnoreCase(role)) {
            throw ApiException.unauthorized("unavailable account");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (twoFactor.isEnabled(userId)) {
            String challengeId = twoFactor.startChallenge(user);
            out.put("state", "2fa_required");
            out.put("challenge_id", challengeId);
            out.put("channel", twoFactor.challengeChannel(challengeId, userId));
            return out;
        }
        AuthTokens tokens = refreshTokens.issueNew(username, userId, user.getString("hash_password"), role);
        out.put("state", "ok");
        out.put("authToken", tokens.authToken());
        out.put("refreshToken", tokens.refreshToken());
        return out;
    }
}
