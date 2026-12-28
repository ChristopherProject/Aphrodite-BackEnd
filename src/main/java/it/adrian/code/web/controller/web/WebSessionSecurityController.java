package it.adrian.code.web.controller.web;

import it.adrian.code.repository.RefreshTokenRepository;
import it.adrian.code.service.AccountSecurity;
import it.adrian.code.service.RefreshTokenService;
import it.adrian.code.service.TwoFactorService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequiredArgsConstructor
@RequestMapping("/web/account/security")
public class WebSessionSecurityController {
    private static final Set<Long> IDLE = Set.of(900L, 3600L, 86400L, 604800L);
    private static final Set<Long> LIFETIME = Set.of(86400L, 604800L, 2592000L);
    private final RefreshTokenRepository store;
    private final RefreshTokenService sessions;
    private final AccountSecurity security;
    private final TwoFactorService factors;

    public record SignIn(String device, long at, boolean current, boolean unread) {}

    @GetMapping("/history")
    public List<SignIn> history(@AuthUser AuthenticatedUser user) {
        var seen = store.notifiedThrough(user.userId(), user.sessionId());
        return store.history(user.userId()).stream().map(row -> {
            boolean current = user.sessionId().equals(row.getString("_id"));
            var at = row.getDate("at");
            return new SignIn(row.getString("device"), at.getTime(), current, !current && at.after(seen));
        }).toList();
    }

    @PostMapping("/seen")
    public void seen(@AuthUser AuthenticatedUser user, @RequestParam long through) {
        store.acknowledge(user.userId(), user.sessionId(), through);
    }

    @PostMapping("/clear")
    public void clear(@AuthUser AuthenticatedUser user, @RequestParam String password) {
        security.confirm(user.userId(), password);
        store.clearHistory(user.userId());
    }

    @PostMapping("/active")
    public void active(@AuthUser AuthenticatedUser user) {
        if (!store.touch(user.userId(), user.sessionId())) throw ApiException.unauthorized("expired");
    }

    @PostMapping("/rename")
    public void rename(@AuthUser AuthenticatedUser user, @RequestParam String id, @RequestParam String alias) {
        String name = alias.strip();
        if (name.length() > 60 || name.codePoints().anyMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.FORMAT && c != 0x200d)) {
            throw ApiException.badRequest("invalid device name");
        }
        if (!store.rename(user.userId(), id, name)) throw ApiException.notFound("session not found");
    }

    @PostMapping("/policy")
    public void policy(@AuthUser AuthenticatedUser user, @RequestParam String password,
                       @RequestParam long idle, @RequestParam long lifetime) {
        if (!IDLE.contains(idle) || !LIFETIME.contains(lifetime) || idle > lifetime) {
            throw ApiException.badRequest("invalid session limits");
        }
        security.confirm(user.userId(), password);
        if (!store.configure(user.userId(), user.sessionId(), idle, lifetime)) {
            throw ApiException.badRequest("sign in again for this lifetime");
        }
    }

    @PostMapping("/revoke-others")
    public Map<String, Integer> others(@AuthUser AuthenticatedUser user, @RequestParam String password) {
        security.confirm(user.userId(), password);
        return Map.of("count", sessions.revokeOthers(user.userId(), user.sessionId()));
    }

    @GetMapping("/codes")
    public Map<String, Integer> remaining(@AuthUser AuthenticatedUser user) {
        return Map.of("remaining", factors.remaining(user.userId()));
    }

    @PostMapping("/codes/start")
    public Map<String, Object> start(@AuthUser AuthenticatedUser user, @RequestParam String password) {
        return factors.startCodes(security.confirm(user.userId(), password), user.sessionId());
    }

    @PostMapping("/codes/confirm")
    public Map<String, List<String>> confirm(@AuthUser AuthenticatedUser user,
                                             @RequestParam("challenge_id") String challenge,
                                             @RequestParam("otp_code") String code) {
        return Map.of("codes", factors.issueCodes(user.userId(), user.sessionId(), challenge, code));
    }
}
