package it.adrian.code.web.controller.web;

import it.adrian.code.repository.UserRepository;
import it.adrian.code.service.PrivacyService;
import it.adrian.code.service.AccountSecurity;
import it.adrian.code.service.TwoFactorService;
import it.adrian.code.service.PasskeyService;
import it.adrian.code.web.security.AuthUser;
import it.adrian.code.web.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * User-facing settings page: privacy gates and 2FA opt-in. Privacy fields
 * accept {@code everyone} / {@code friends} / {@code nobody} (default
 * {@code friends}). 2FA toggle stores {@code two_factor.enabled} +
 * {@code two_factor.channel} on the user document.
 */
@Controller
@RequiredArgsConstructor
public class WebSettingsController {

    private final PrivacyService privacy;
    private final TwoFactorService twoFactor;
    private final PasskeyService passkeys;
    private final UserRepository users;
    private final AccountSecurity security;

    /***
     *
     * @param caller authenticated user
     * @param model view model
     * @return the settings view name with current privacy + 2FA values.
     */
    @GetMapping("/settings")
    public String settingsView(@AuthUser AuthenticatedUser caller, Model model) {
        model.addAttribute("privacy", privacy.currentPolicy(caller.userId()));
        Document account = users.findById(caller.userId()).orElseThrow();
        model.addAttribute("canTotp", twoFactor.totpAvailable());
        model.addAttribute("canEmail", !account.get("recovery_email", "").isBlank());
        model.addAttribute("canSms", twoFactor.smsAvailable() && !account.get("number", "").isBlank());
        Document tfa = users.getTwoFactor(caller.userId());
        model.addAttribute("twoFactorEnabled", Boolean.TRUE.equals(tfa.getBoolean("enabled")));
        model.addAttribute("twoFactorChannel", tfa.getString("channel") == null ? "email" : tfa.getString("channel"));
        model.addAttribute("passkeyOrigin", passkeys.origin());
        return "settings";
    }

    /***
     *
     * @param caller authenticated user
     * @param lastSeen privacy for last_seen field
     * @param calls privacy for incoming calls
     * @param messages privacy for incoming messages
     * @return success flag JSON.
     */
    @PostMapping("/web/settings/privacy")
    @ResponseBody
    public Map<String, Object> updatePrivacy(@AuthUser AuthenticatedUser caller,
                                             @RequestParam("last_seen") String lastSeen,
                                             @RequestParam("calls") String calls,
                                             @RequestParam("messages") String messages) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put(PrivacyService.FIELD_LAST_SEEN, lastSeen);
        p.put(PrivacyService.FIELD_CALLS, calls);
        p.put(PrivacyService.FIELD_MESSAGES, messages);
        privacy.update(caller.userId(), p);
        return Map.of("ok", true);
    }

    @PostMapping("/web/settings/2fa")
    @ResponseBody
    public Map<String, Object> configure(@AuthUser AuthenticatedUser caller,
                                         @RequestParam boolean enabled, @RequestParam String password,
                                         @RequestParam(required = false) String channel) {
        Document account = security.confirm(caller.userId(), password);
        return twoFactor.startConfiguration(account, caller.sessionId(), enabled, channel);
    }

    @PostMapping("/web/settings/2fa/confirm")
    @ResponseBody
    public Map<String, Object> confirm(@AuthUser AuthenticatedUser caller,
                                      @RequestParam("challenge_id") String challenge,
                                      @RequestParam("otp_code") String code) {
        boolean enabled = twoFactor.finishConfiguration(caller.userId(), caller.sessionId(), challenge, code);
        return Map.of("ok", true, "enabled", enabled);
    }
}
