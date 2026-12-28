package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PendingLoginRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.web.exception.ApiException;
import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Objects;

/** Bind each one-time code to one operation. Policy changes require proof
 * of the new destination on enable and of the existing channel on disable. */
@Service
@RequiredArgsConstructor
public class TwoFactorService {
    private final UserRepository users;
    private final PendingLoginRepository pending;
    private final PasswordService passwords;
    private final MailService mail;
    private final SmsService sms;
    private final RefreshTokenService refreshTokens;
    private final RateLimiter rateLimiter;
    private final AphroditeProperties props;

    public boolean isEnabled(String userId) {
        return users.getTwoFactor(userId).getBoolean("enabled", false);
    }

    public OtpChannel preferredChannel(String userId) {
        return OtpChannel.from(users.getTwoFactor(userId).getString("channel"));
    }

    public boolean smsAvailable() {
        var settings = props.getSms();
        return "twilio".equalsIgnoreCase(settings.getProvider()) &&
                !settings.getAccountSid().isBlank() && !settings.getAuthToken().isBlank() &&
                !settings.getFromNumber().isBlank();
    }

    public String startConfiguration(Document account, String session, boolean enable, String channel) {
        String owner = account.getString("_id");
        if (session == null || enable == isEnabled(owner)) throw ApiException.badRequest("refresh settings");
        if (enable && !"sms".equals(channel) && !"email".equals(channel)) {
            throw ApiException.badRequest("invalid channel");
        }
        return send(account, enable ? OtpChannel.from(channel) : preferredChannel(owner), session, enable);
    }

    public boolean finishConfiguration(String user, String session, String challenge, String code) {
        Document request = redeem(challenge, code, user, session);
        boolean enabled = request.getBoolean("enabled");
        String channel = request.getString("channel");
        if (isEnabled(user) == enabled) throw ApiException.badRequest("refresh settings");
        users.setTwoFactor(user, enabled, channel);
        users.verifyContact(user, channel);
        pending.invalidate(user);
        return enabled;
    }

    public String startChallenge(Document user) {
        return send(user, preferredChannel(user.getString("_id")), null, true);
    }

    private String send(Document account, OtpChannel via, String session, boolean enable) {
        var limits = props.getRateLimit();
        String owner = account.getString("_id");
        String key = (session == null ? "login-otp:" : "settings-otp:") + owner;
        if (!rateLimiter.tryAcquire(key, limits.getOtpSendMaxAttempts(), limits.getOtpSendWindowMs())) {
            throw ApiException.tooMany("try again later");
        }
        String recipient = account.getString(via == OtpChannel.EMAIL ? "recovery_email" : "number");
        if (recipient == null || recipient.isBlank() || (via == OtpChannel.SMS && !smsAvailable())) {
            throw ApiException.badRequest("delivery unavailable");
        }
        String code = IdGenerator.generateOtpCode();
        String id = pending.create(owner, passwords.hash(code), props.getJwt().getLogin2faTtlSeconds(),
                via.name().toLowerCase(Locale.ROOT), session, enable);
        try {
            if (via == OtpChannel.SMS) sms.send(recipient, "Aphrodite verification code: " + code);
            else mail.sendOtp(recipient, account.getString("username"), code);
            return id;
        } catch (MessagingException | RuntimeException e) {
            pending.consume(id);
            throw ApiException.internal("delivery failed");
        }
    }

    private Document redeem(String challenge, String code, String user, String session) {
        var limits = props.getRateLimit();
        String key = "2fa-verify:" + challenge;
        if (!rateLimiter.tryAcquire(key, limits.getOtpVerifyMaxAttempts(), limits.getOtpVerifyWindowMs())) {
            throw ApiException.tooMany("try again later");
        }
        Document request = pending.findById(challenge)
                .filter(row -> (user == null ? "login" : "configure").equals(row.getString("purpose")))
                .filter(row -> user == null || user.equals(row.getString("user_id")))
                .filter(row -> Objects.equals(session, row.getString("session_id")))
                .orElseThrow(() -> ApiException.unauthorized("challenge expired"));
        if (!passwords.verify(code, request.getString("otp_hash")) || !pending.consume(challenge)) {
            throw ApiException.unauthorized("invalid code");
        }
        rateLimiter.reset(key);
        return request;
    }

    public AuthTokens redeemChallenge(String challengeId, String otpCode) {
        Document request = redeem(challengeId, otpCode, null, null);
        String owner = request.getString("user_id");
        Document user = users.findById(owner)
                .filter(row -> !row.getBoolean("banned", false) && !row.containsKey("deleting") && isEnabled(owner))
                .orElseThrow(() -> ApiException.unauthorized("unavailable account"));
        return refreshTokens.issueNew(user.getString("username"), owner,
                user.getString("hash_password"), user.getString("role") == null ? "user" : user.getString("role"));
    }
}
