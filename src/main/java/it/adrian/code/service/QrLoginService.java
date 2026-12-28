package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.QrChallengeRepository;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Telegram-style QR passwordless login. The originating device starts a short
 * TTL challenge and shows the QR; an already-authenticated peer scans it and
 * approves. The originator polls {@code status} and, on approval, redeems for
 * a fresh {@code AuthTokens} pair. Single-use guards: nonce binding prevents
 * approving by id alone, status transition is enforced by an atomic update,
 * and {@code redeem} deletes the row so a successful approval cannot be
 * reused by a different polling client.
 */
@Service
@RequiredArgsConstructor
public class QrLoginService {

    private final QrChallengeRepository challenges;
    private final UserRepository users;
    private final RefreshTokenService refreshTokens;
    private final RefreshTokenRepository linkedDevices;
    private final AccountSecurity security;
    private final AphroditeProperties props;

    /***
     *
     * @return {challenge_id, nonce, payload, ttl_seconds} — the QR carries
     *         {@code payload} (challenge_id + nonce serialised), the originator
     *         keeps the {@code challenge_id} for polling.
     */
    public Map<String, Object> start() {
        Document doc = challenges.create(props.getJwt().getQrChallengeTtlSeconds());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("challenge_id", doc.getString("_id"));
        out.put("nonce", doc.getString("nonce"));
        out.put("payload", "aphrodite-qr:" + doc.getString("_id") + ":" + doc.getString("nonce"));
        out.put("ttl_seconds", props.getJwt().getQrChallengeTtlSeconds());
        return out;
    }

    /***
     *
     * @param challengeId challenge id from the scanned QR
     * @param nonce nonce from the scanned QR (must match the stored one)
     * @param approverUserId authenticated user approving the login
     * @param session device session that approved the login
     * @param password current password when recent proof has expired
     * @throws ApiException 400 if challenge missing/expired/already used or
     *         the nonce is wrong.
     */
    public void approve(String challengeId, String nonce, String approverUserId, String session, String password) {
        if (!linkedDevices.recentlySignedIn(approverUserId, session)) {
            if (password == null) throw ApiException.forbidden("password required");
            security.confirm(approverUserId, password);
        }
        if (!challenges.approve(challengeId, nonce, approverUserId, session)) {
            throw ApiException.badRequest("challenge not found, expired or already approved");
        }
    }

    /***
     *
     * @param challengeId challenge id polled by the originating device
     * @return current status: {@code pending} (still waiting), {@code approved}
     *         with the issued tokens, or {@code expired} (challenge gone).
     */
    public Map<String, Object> status(String challengeId) {
        Document doc = challenges.findById(challengeId).orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        if (doc == null) {
            out.put("status", "expired");
            return out;
        }
        String status = doc.getString("status");
        out.put("status", status);
        if (QrChallengeRepository.STATUS_APPROVED.equals(status)) {
            var claimed = challenges.claim(challengeId).orElse(null);
            if (claimed == null || !linkedDevices.active(claimed.getString("approved_user_id"),
                    claimed.getString("approved_session"))) {
                out.put("status", "expired");
                return out;
            }
            String userId = claimed.getString("approved_user_id");
            Document user = users.findById(userId)
                    .orElseThrow(() -> ApiException.unauthorized("approver no longer exists"));
            String role = user.getString("role") == null ? "user" : user.getString("role");
            AuthTokens tokens = refreshTokens.issueNew(user.getString("username"), userId,
                    user.getString("hash_password"), role);
            out.put("authToken", tokens.authToken());
            out.put("refreshToken", tokens.refreshToken());
        }
        return out;
    }
}
