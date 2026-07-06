package it.adrian.code.service;

import com.fasterxml.jackson.databind.JsonNode;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * Issues and rotates refresh tokens. On rotation the old token is revoked and
 * a new one is issued in the same {@code family_id}; if a revoked token is
 * presented again (token theft signal) the entire family is nuked, kicking
 * every device descended from that login.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private final RefreshTokenRepository tokens;
    private final UserRepository users;
    private final JwtService jwt;
    private final ChainKeyRatchetService chainRatchet;
    private final AphroditeProperties props;

    /***
     *
     * @param username account username
     * @param userId account id
     * @param hashedPassword stored password hash (passed straight into the JWT payload)
     * @param role account role
     * @return fresh JWT + brand-new refresh token (new family).
     */
    public AuthTokens issueNew(String username, String userId, String hashedPassword, String role) {
        String familyId = UUID.randomUUID().toString();
        String refresh = tokens.issue(userId, familyId, props.getJwt().getRefreshExpirationSeconds());
        String access = jwt.issue(username, userId, hashedPassword, role);
        return new AuthTokens(access, refresh);
    }

    /***
     *
     * @param presentedRefresh refresh token sent by the caller
     * @return the next pair (new JWT + new rotated refresh) on success.
     * @throws ApiException 401 when the refresh is unknown, expired or already
     *                      revoked (in the latter case the whole family is
     *                      revoked as well to handle token theft).
     */
    public AuthTokens rotate(String presentedRefresh) {
        Document doc = tokens.findByToken(presentedRefresh)
                .orElseThrow(() -> ApiException.unauthorized("invalid refresh token"));
        boolean revoked = Boolean.TRUE.equals(doc.getBoolean("revoked"));
        String familyId = doc.getString("family_id");
        if (revoked) {
            log.warn("REUSE detected on revoked refresh token (family={}) — revoking whole family", familyId);
            tokens.revokeFamily(familyId);
            throw ApiException.unauthorized("refresh token replay detected");
        }
        java.util.Date expires = doc.getDate("expires_at");
        if (expires != null && expires.getTime() < System.currentTimeMillis()) {
            tokens.revoke(presentedRefresh);
            throw ApiException.unauthorized("refresh token expired");
        }
        String userId = doc.getString("user_id");
        Document user = users.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("user no longer exists"));
        if (Boolean.TRUE.equals(user.getBoolean("banned"))) {
            tokens.revokeFamily(familyId);
            throw ApiException.unauthorized("account banned");
        }
        // Rotation: new token in the same family, old one revoked.
        tokens.revoke(presentedRefresh);
        String newRefresh = tokens.issue(userId, familyId, props.getJwt().getRefreshExpirationSeconds());
        String role = user.getString("role") == null ? "user" : user.getString("role");
        String newAccess = jwt.issue(user.getString("username"), userId,
                user.getString("hash_password"), role);
        return new AuthTokens(newAccess, newRefresh);
    }

    /***
     *
     * @param presentedRefresh refresh token to revoke (used on logout)
     */
    public void revoke(String presentedRefresh) {
        tokens.findByToken(presentedRefresh).ifPresent(d -> {
            chainRatchet.invalidateByFamilyId(d.getString("family_id"));
            tokens.revoke(presentedRefresh);
        });
    }

    /***
     *
     * @param refreshToken opaque refresh token
     * @return rotation family id when known.
     */
    public Optional<String> familyIdForRefreshToken(String refreshToken) {
        return tokens.familyIdFor(refreshToken);
    }

    /***
     *
     * @param userId user whose all sessions should be terminated
     */
    public void revokeAllForUser(String userId) {
        tokens.deleteAllForUser(userId);
        chainRatchet.invalidateAllForUser(userId);
    }
}
