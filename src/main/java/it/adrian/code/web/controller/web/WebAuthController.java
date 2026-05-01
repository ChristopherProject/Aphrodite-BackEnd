package it.adrian.code.web.controller.web;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.service.AuthService;
import it.adrian.code.service.AuthTokens;
import it.adrian.code.service.QrLoginService;
import it.adrian.code.service.RefreshTokenService;
import it.adrian.code.service.RegistrationService;
import it.adrian.code.service.TwoFactorService;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.JwtAuthenticationFilter;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Browser-facing auth endpoints. All return JSON {@code {ok, redirect, error}}
 * so the JSP forms drive navigation with fetch (AJAX-only convention).
 * Tokens land on two HTTP-only cookies: {@code aphrodite_session} (short JWT)
 * and {@code aphrodite_refresh} (long-lived rotating refresh).
 */
@Controller
@RequiredArgsConstructor
public class WebAuthController {

    public static final String REFRESH_COOKIE_NAME = "aphrodite_refresh";

    private final AuthService auth;
    private final RegistrationService registration;
    private final RefreshTokenService refreshTokens;
    private final TwoFactorService twoFactor;
    private final QrLoginService qrLogin;
    private final AphroditeProperties props;

    /***
     *
     * @param request the incoming request (used to detect an existing session)
     * @return redirect to {@code /chat} when already logged in, otherwise the
     *         login view.
     */
    @GetMapping("/")
    public String home(HttpServletRequest request) {
        return JwtAuthenticationFilter.extractToken(request) != null ? "redirect:/chat" : "redirect:/login";
    }

    @GetMapping("/login")
    public String loginView() {
        return "login";
    }

    @GetMapping("/register")
    public String registerView() {
        return "register";
    }

    @GetMapping("/login/qr")
    public String qrView() {
        return "qr-login";
    }

    /***
     *
     * @param username form-submitted username
     * @param password form-submitted password
     * @param response servlet response (cookie target on success)
     * @return JSON {@code {ok, redirect}} on success or {@code {ok:false,
     *         error}} on failure; {@code {ok:true, two_factor:true,
     *         challenge_id}} when the user has 2FA enabled.
     */
    @PostMapping("/web/login")
    @ResponseBody
    public Map<String, Object> login(@RequestParam String username,
                                     @RequestParam String password,
                                     HttpServletResponse response) {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            Map<String, Object> result = auth.login(username, password);
            if ("2fa_required".equals(result.get("state"))) {
                body.put("ok", true);
                body.put("two_factor", true);
                body.put("challenge_id", result.get("challenge_id"));
                return body;
            }
            String access = (String) result.get("authToken");
            String refresh = (String) result.get("refreshToken");
            installTokens(response, access, refresh);
            body.put("ok", true);
            body.put("redirect", "/chat");
        } catch (ApiException ex) {
            body.put("ok", false);
            body.put("error", ex.getMessage());
        }
        return body;
    }

    /***
     *
     * @param challengeId challenge id from the 2FA step
     * @param otpCode OTP from email/SMS
     * @param response cookie target on success
     * @return {@code {ok, redirect}}.
     */
    @PostMapping("/web/login/2fa")
    @ResponseBody
    public Map<String, Object> login2fa(@RequestParam("challenge_id") String challengeId,
                                        @RequestParam("otp_code") String otpCode,
                                        HttpServletResponse response) {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            AuthTokens tokens = twoFactor.redeemChallenge(challengeId, otpCode);
            installTokens(response, tokens.authToken(), tokens.refreshToken());
            body.put("ok", true);
            body.put("redirect", "/chat");
        } catch (ApiException ex) {
            body.put("ok", false);
            body.put("error", ex.getMessage());
        }
        return body;
    }

    @PostMapping("/web/register/start")
    @ResponseBody
    public Map<String, Object> registerStart(@RequestParam String username,
                                             @RequestParam String password,
                                             @RequestParam("country_code") String countryCode,
                                             @RequestParam String number,
                                             @RequestParam(value = "email", required = false) String email,
                                             @RequestParam(value = "channel", required = false) String channel) {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            String challenge = registration.start(username, password, countryCode, number, email,
                    it.adrian.code.service.OtpChannel.from(channel));
            body.put("ok", true);
            body.put("challenge_id", challenge);
        } catch (ApiException ex) {
            body.put("ok", false);
            body.put("error", ex.getMessage());
        }
        return body;
    }

    @PostMapping("/web/register/confirm")
    @ResponseBody
    public Map<String, Object> registerConfirm(@RequestParam("challenge_id") String challengeId,
                                               @RequestParam("otp_code") String otpCode,
                                               HttpServletResponse response) {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            AuthTokens tokens = registration.confirm(challengeId, otpCode);
            installTokens(response, tokens.authToken(), tokens.refreshToken());
            body.put("ok", true);
            body.put("redirect", "/chat");
        } catch (ApiException ex) {
            body.put("ok", false);
            body.put("error", ex.getMessage());
        }
        return body;
    }

    /***
     *
     * @param request to read the refresh cookie
     * @param response cookie target on success
     * @return {@code {ok}} on success — JS auto-calls this ~14m after login.
     */
    @PostMapping("/web/auth/refresh")
    @ResponseBody
    public Map<String, Object> refresh(HttpServletRequest request, HttpServletResponse response) {
        Map<String, Object> body = new LinkedHashMap<>();
        String refresh = readCookie(request, REFRESH_COOKIE_NAME);
        if (refresh == null) {
            body.put("ok", false);
            body.put("error", "no refresh cookie");
            return body;
        }
        try {
            AuthTokens tokens = refreshTokens.rotate(refresh);
            installTokens(response, tokens.authToken(), tokens.refreshToken());
            body.put("ok", true);
        } catch (ApiException ex) {
            installTokens(response, "", ""); // clear both
            body.put("ok", false);
            body.put("error", ex.getMessage());
        }
        return body;
    }

    /***
     *
     * @param request to read the refresh cookie (revoke server-side)
     * @param response cookie target (clears both)
     * @return JSON acknowledgement with the redirect target.
     */
    @PostMapping("/web/logout")
    @ResponseBody
    public Map<String, Object> logout(HttpServletRequest request, HttpServletResponse response) {
        String refresh = readCookie(request, REFRESH_COOKIE_NAME);
        if (refresh != null) refreshTokens.revoke(refresh);
        installTokens(response, "", "");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("redirect", "/login");
        return body;
    }

    /***
     *
     * @return {@code {challenge_id, payload, ttl_seconds}} for the originator
     *         to render as a QR.
     */
    @PostMapping("/web/auth/qr/start")
    @ResponseBody
    public Map<String, Object> qrStart() {
        return qrLogin.start();
    }

    /***
     *
     * @param challengeId challenge id polled by the originating browser
     * @param response cookie target if approved
     * @return {@code {status, redirect?}}; on {@code approved} the cookies are
     *         installed and the JS does {@code location.href = redirect} for a
     *         full reload (sidebar / icons / privacy reflect the new session).
     */
    @GetMapping("/web/auth/qr/status")
    @ResponseBody
    public Map<String, Object> qrStatus(@RequestParam("challenge_id") String challengeId,
                                        HttpServletResponse response) {
        Map<String, Object> result = qrLogin.status(challengeId);
        if ("approved".equals(result.get("status"))) {
            installTokens(response, (String) result.get("authToken"), (String) result.get("refreshToken"));
            // Don't leak the tokens through the JSON; the cookies are enough
            // and the JS only needs to know it can navigate.
            result.remove("authToken");
            result.remove("refreshToken");
            result.put("redirect", "/chat");
        }
        return result;
    }

    private void installTokens(HttpServletResponse response, String access, String refresh) {
        long accessTtl = access == null || access.isEmpty() ? 0 : props.getJwt().getExpirationSeconds();
        long refreshTtl = refresh == null || refresh.isEmpty() ? 0 : props.getJwt().getRefreshExpirationSeconds();
        response.addCookie(buildCookie(JwtAuthenticationFilter.SESSION_COOKIE_NAME, access, (int) accessTtl));
        response.addCookie(buildCookie(REFRESH_COOKIE_NAME, refresh, (int) refreshTtl));
    }

    private Cookie buildCookie(String name, String value, int ttlSeconds) {
        Cookie cookie = new Cookie(name, value == null ? "" : value);
        cookie.setHttpOnly(true);
        cookie.setPath("/");
        cookie.setMaxAge(ttlSeconds);
        cookie.setSecure(props.getSecurity().isCookieSecure());
        return cookie;
    }

    private String readCookie(HttpServletRequest req, String name) {
        if (req.getCookies() == null) return null;
        for (Cookie c : req.getCookies()) {
            if (name.equals(c.getName())) return c.getValue();
        }
        return null;
    }
}
