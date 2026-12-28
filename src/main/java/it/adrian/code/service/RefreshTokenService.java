package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.signaling.RealtimeNotifier;
import it.adrian.code.web.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RefreshTokenService {
    private final RefreshTokenRepository tokens;
    private final UserRepository users;
    private final JwtService jwt;
    private final ChainKeyRatchetService chainRatchet;
    private final AphroditeProperties props;

    private RealtimeNotifier events;

    @org.springframework.beans.factory.annotation.Autowired
    void attachNotifications(RealtimeNotifier events) {
        this.events = events;
    }

    public record Device(String id, String label, long created, long refreshed, long expires, boolean current,
                         String alias, long activeAt, long idle, long lifetime) {}

    // Keep only coarse platform labels, never a raw browser fingerprint or address.
    static String device(String agent) {
        if (agent == null) return "API";
        String browser = agent.contains("Edg/") ? "Edge" :
                agent.contains("Firefox/") || agent.contains("FxiOS/") ? "Firefox" :
                agent.contains("Chrome/") || agent.contains("CriOS/") ? "Chrome" :
                agent.contains("Safari/") ? "Safari" : "API";
        String platform = agent.contains("Android") ? "Android" :
                agent.contains("iPhone") || agent.contains("iPad") ? "iOS" :
                agent.contains("Windows") ? "Windows" : agent.contains("Macintosh") ? "macOS" :
                agent.contains("Linux") ? "Linux" : "";
        return platform.isEmpty() ? browser : browser + " · " + platform;
    }

    public AuthTokens issueNew(String username, String userId, String hashedPassword, String role) {
        String family = UUID.randomUUID().toString();
        String agent = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getHeader("User-Agent") : null;
        String refresh = tokens.issue(userId, family, props.getJwt().getRefreshExpirationSeconds(), device(agent));
        // A login may have begun just before a password reset or account erasure.
        // Confirm the version after insertion so a concurrent revoke-all wins.
        if (users.findById(userId).filter(row -> hashedPassword.equals(row.getString("hash_password"))
                && !row.getBoolean("banned", false) && !row.containsKey("deleting")).isEmpty()) {
            tokens.revokeFamily(userId, family);
            throw ApiException.unauthorized("account changed");
        }
        String access = jwt.issue(username, userId, hashedPassword, role, family);
        tokens.signedIn(userId, family, device(agent));
        if (events != null) events.loginChanged(userId, family);
        return new AuthTokens(access, refresh);
    }

    public AuthTokens rotate(String presentedRefresh) {
        Document doc = tokens.findByToken(presentedRefresh)
                .orElseThrow(() -> ApiException.unauthorized("invalid refresh token"));
        String family = doc.getString("family_id");
        String owner = doc.getString("user_id");
        if (Boolean.TRUE.equals(doc.getBoolean("revoked"))) {
            revokeSession(owner, family);
            throw ApiException.unauthorized("refresh token replay detected");
        }
        Document user = users.findById(owner)
                .orElseThrow(() -> ApiException.unauthorized("user no longer exists"));
        if (Boolean.TRUE.equals(user.getBoolean("banned")) || user.containsKey("deleting")) {
            revokeSession(owner, family);
            throw ApiException.unauthorized("account unavailable");
        }
        String next = tokens.rotate(presentedRefresh, props.getJwt().getRefreshExpirationSeconds())
                .orElseThrow(() -> ApiException.unauthorized("refresh token expired or already used"));
        return new AuthTokens(jwt.issue(user.getString("username"), owner,
                user.getString("hash_password"), user.getString("role") == null ? "user" : user.getString("role"),
                family), next);
    }

    public void revoke(String presentedRefresh) {
        // The caller clears local state before leaving. Keep its stream alive
        // through the response to avoid racing cleanup with the expiry redirect.
        tokens.findByToken(presentedRefresh).ifPresent(row ->
                revoke(row.getString("user_id"), row.getString("family_id")));
    }

    public Optional<String> familyIdForRefreshToken(String refreshToken, String owner) {
        return tokens.familyIdFor(refreshToken, owner);
    }

    public List<Device> sessions(String owner, String current) {
        return tokens.sessions(owner).stream().map(row -> {
            String id = row.getString("family_id");
            long created = ((Number) row.get("issued_at")).longValue();
            long refreshed = row.get("refreshed_at") instanceof Number time ? time.longValue() : created;
            long lifetime = row.get("absolute_until", created + RefreshTokenRepository.DEFAULT_LIFETIME);
            long idle = row.get("idle_until", refreshed + RefreshTokenRepository.DEFAULT_IDLE);
            return new Device(id, row.get("device", "API"), created, refreshed,
                    Math.min(row.getDate("expires_at").getTime() / 1000, Math.min(lifetime, idle)), id.equals(current),
                    row.get("alias", ""), row.get("active_at", refreshed),
                    row.get("idle_seconds", RefreshTokenRepository.DEFAULT_IDLE), lifetime - created);
        }).toList();
    }

    public boolean revokeSession(String owner, String family) {
        if (!revoke(owner, family)) return false;
        if (events != null) events.devicesChanged(owner);
        return true;
    }

    private boolean revoke(String owner, String family) {
        if (family == null || !tokens.revokeFamily(owner, family)) return false;
        chainRatchet.invalidateByFamilyId(family);
        return true;
    }

    public boolean recentlySignedIn(String owner, String family) {
        return tokens.recentlySignedIn(owner, family);
    }

    public int revokeOthers(String owner, String current) {
        if (!tokens.active(owner, current)) throw ApiException.unauthorized("invalid session");
        int count = 0;
        for (String id : tokens.others(owner, current)) {
            if (revoke(owner, id)) count++;
        }
        if (count > 0 && events != null) events.devicesChanged(owner);
        return count;
    }

    public void revokeAllForUser(String userId) {
        tokens.deleteAllForUser(userId);
        chainRatchet.invalidateAllForUser(userId);
    }
}
