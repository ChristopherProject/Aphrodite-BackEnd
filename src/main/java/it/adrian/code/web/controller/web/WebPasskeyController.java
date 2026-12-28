package it.adrian.code.web.controller.web;

import it.adrian.code.repository.PasskeyRepository;
import it.adrian.code.service.PasskeyService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class WebPasskeyController {
    private static final String PENDING = "aphrodite_passkey";
    private final PasskeyService passkeys;
    private final WebAuthController login;

    @GetMapping("/web/account/passkeys")
    public List<PasskeyRepository.Device> list(@AuthUser AuthenticatedUser caller) {
        return passkeys.list(caller.userId());
    }

    @PostMapping("/web/account/passkeys/start")
    public PasskeyService.Options start(@AuthUser AuthenticatedUser caller, @RequestHeader("Origin") String origin,
                                        @RequestParam String password, @RequestParam String label) {
        return passkeys.register(origin, caller, password, label);
    }

    @PostMapping("/web/account/passkeys/finish")
    public Map<String, Boolean> add(@AuthUser AuthenticatedUser caller, @RequestHeader("Origin") String origin,
                                    @RequestParam String challenge, @RequestParam String credential) {
        passkeys.complete(origin, caller, challenge, credential);
        return Map.of("ok", true);
    }

    @PostMapping("/web/account/passkeys/remove")
    public Map<String, Boolean> remove(@AuthUser AuthenticatedUser caller, @RequestParam String password,
                                       @RequestParam String id) {
        passkeys.remove(caller.userId(), password, id);
        return Map.of("ok", true);
    }

    @PostMapping("/web/account/unlock/start")
    public PasskeyService.Options unlockOptions(@AuthUser AuthenticatedUser caller, @RequestHeader("Origin") String origin) {
        return passkeys.unlockOptions(origin, caller);
    }

    @PostMapping("/web/account/unlock/finish")
    public Map<String, Boolean> unlock(@AuthUser AuthenticatedUser caller, @RequestHeader("Origin") String origin,
                                        @RequestParam String challenge, @RequestParam String credential) {
        passkeys.unlock(origin, caller, challenge, credential);
        return Map.of("ok", true);
    }

    private Cookie pending(String id, int age) {
        var cookie = new Cookie(PENDING, id);
        cookie.setPath("/web/login/passkey");
        cookie.setHttpOnly(true);
        cookie.setAttribute("SameSite", "Strict");
        cookie.setSecure(passkeys.origin().startsWith("https://"));
        cookie.setMaxAge(age);
        return cookie;
    }

    @PostMapping("/web/login/passkey/start")
    public Map<String, String> loginOptions(@RequestHeader("Origin") String origin, HttpServletRequest request,
                                            HttpServletResponse response) {
        var options = passkeys.start(origin, request.getRemoteAddr());
        response.addCookie(pending(options.challenge(), 120));
        return Map.of("options", options.options());
    }

    @PostMapping("/web/login/passkey/finish")
    public Map<String, Object> login(@RequestHeader("Origin") String origin, @CookieValue(PENDING) String id,
                                     @RequestParam String credential, HttpServletResponse response) {
        response.addCookie(pending("", 0));
        return login.completeLogin(passkeys.finish(origin, id, credential), response);
    }
}
