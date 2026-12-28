package it.adrian.code.web.controller.web;

import it.adrian.code.service.AccountArchive;
import it.adrian.code.service.AccountErasure;
import it.adrian.code.service.AccountSecurity;
import it.adrian.code.service.RefreshTokenService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/web/account")
public class WebAccountController {
    private final RefreshTokenService sessions;
    private final AccountSecurity security;
    private final AccountArchive archive;
    private final AccountErasure erasure;
    private final WebAuthController auth;

    @GetMapping("/current")
    public Map<String, String> current(@AuthUser AuthenticatedUser caller) {
        return Map.of("userId", caller.userId());
    }

    @GetMapping("/sessions")
    public List<RefreshTokenService.Device> list(@AuthUser AuthenticatedUser caller) {
        return sessions.sessions(caller.userId(), caller.sessionId());
    }

    @PostMapping("/sessions/revoke")
    public Map<String, Boolean> revoke(@AuthUser AuthenticatedUser caller, @RequestParam String id,
                                       @RequestParam(required = false) String password) {
        if (id.equals(caller.sessionId())) throw ApiException.badRequest("use logout for this session");
        if (!sessions.recentlySignedIn(caller.userId(), caller.sessionId())) {
            if (password == null) throw ApiException.forbidden("password required");
            security.confirm(caller.userId(), password);
        }
        if (!sessions.revokeSession(caller.userId(), id)) throw ApiException.notFound("session not found");
        return Map.of("ok", true);
    }

    @PostMapping("/export")
    public void export(@AuthUser AuthenticatedUser caller, @RequestParam String password,
                       HttpServletResponse response) throws IOException {
        var account = security.confirm(caller.userId(), password);
        response.setContentType("application/json");
        response.setHeader("Content-Disposition", "attachment; filename=\"aphrodite-account.json\"");
        response.setHeader("Cache-Control", "private, no-store");
        archive.write(account, response.getOutputStream());
    }

    @PostMapping("/delete")
    public Map<String, Boolean> delete(@AuthUser AuthenticatedUser caller, @RequestParam String password,
                                       @RequestParam String confirmation, HttpServletResponse response) {
        erasure.erase(security.confirm(caller.userId(), password), confirmation);
        auth.clearCookies(response);
        return Map.of("ok", true);
    }
}
