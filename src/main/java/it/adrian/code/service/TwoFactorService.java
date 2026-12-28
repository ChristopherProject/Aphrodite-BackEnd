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

import java.time.Instant;
import java.util.Map;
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
    private final TotpService totp;

    public boolean isEnabled(String userId) {
        return users.getTwoFactor(userId).getBoolean("enabled", false);
    }

    public String method(String userId) {
        return users.getTwoFactor(userId).get("channel", "email");
    }

    public boolean totpAvailable() {
        return totp.available();
    }

    public boolean smsAvailable() {
        var settings = props.getSms();
        return "twilio".equalsIgnoreCase(settings.getProvider()) &&
                !settings.getAccountSid().isBlank() && !settings.getAuthToken().isBlank() &&
                !settings.getFromNumber().isBlank();
    }

    public Map<String, Object> startConfiguration(Document account, String session, boolean enable, String channel) {
        String owner = account.getString("_id");
        if (session == null || enable == isEnabled(owner)) throw ApiException.badRequest("refresh settings");
        String method = enable ? channel : method(owner);
        if ("totp".equals(method)) {
            Map<String, String> setup = enable ? totp.setup(account.getString("username")) : Map.of();
            String seed = enable ? totp.seal(owner, setup.get("secret")) : null;
            String id = createAuthenticatorChallenge(owner, seed, session, enable);
            return Map.of("ok", true, "challenge_id", id, "channel", method, "setup", setup);
        }
        if (!"sms".equals(method) && !"email".equals(method)) throw ApiException.badRequest("invalid channel");
        String id = send(account, OtpChannel.from(method), session, enable);
        return Map.of("ok", true, "challenge_id", id, "channel", method);
    }

    private String createAuthenticatorChallenge(String owner, String sealed, String session, boolean enabled) {
        var limits = props.getRateLimit();
        if (!rateLimiter.tryAcquire("totp-start:" + owner, limits.getLoginMaxAttempts(), limits.getLoginWindowMs())) {
            throw ApiException.tooMany("try again later");
        }
        return pending.create(owner, sealed, props.getJwt().getLogin2faTtlSeconds(), "totp", session, enabled);
    }

    public boolean finishConfiguration(String user, String session, String challenge, String code) {
        Document request = redeem(challenge, code, user, session);
        boolean enabled = request.getBoolean("enabled");
        String channel = request.getString("channel");
        if (isEnabled(user) == enabled) throw ApiException.badRequest("refresh settings");
        if ("totp".equals(channel) && enabled) {
            var factor = new Document("enabled", true).append("channel", channel)
                    .append("seed", request.getString("otp_hash")).append("last", request.getLong("counter"));
            if (!users.changeFactor(user, factor)) throw ApiException.badRequest("refresh settings");
        } else {
            users.setTwoFactor(user, enabled, channel);
            if (enabled) users.verifyContact(user, channel);
        }
        pending.invalidate(user);
        return enabled;
    }

    public String startChallenge(Document user) {
        String owner = user.getString("_id");
        String method = method(owner);
        return "totp".equals(method) ? createAuthenticatorChallenge(owner, null, null, true)
                : send(user, OtpChannel.from(method), null, true);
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
        if ("totp".equals(request.getString("channel"))) {
            String owner = request.getString("user_id");
            String attempts = "totp-verify:" + owner;
            if (!rateLimiter.tryAcquire(attempts, limits.getOtpVerifyMaxAttempts(), limits.getOtpVerifyWindowMs())) {
                throw ApiException.tooMany("try again later");
            }
            boolean setup = session != null && request.getBoolean("enabled", false);
            String seed = setup ? request.getString("otp_hash") : users.getTwoFactor(owner).getString("seed");
            long step = totp.verify(owner, seed, code, Instant.now().getEpochSecond());
            if (step < 0 || !setup && !users.spendTotp(owner, seed, step) || !pending.consume(challenge)) {
                throw ApiException.unauthorized("invalid code");
            }
            rateLimiter.reset(attempts);
            rateLimiter.reset("totp-start:" + owner);
            request.put("counter", step);
        } else if (!passwords.verify(code, request.getString("otp_hash")) || !pending.consume(challenge)) {
            throw ApiException.unauthorized("invalid code");
        }
        rateLimiter.reset(key);
        return request;
    }

    public AuthTokens redeemChallenge(String challengeId, String otpCode) {
        Document request = redeem(challengeId, otpCode, null, null);
        String owner = request.getString("user_id");
        Document user = users.findById(owner)
                .filter(row -> !row.getBoolean("banned", false) && !row.containsKey("deleting") && isEnabled(owner)
                        && method(owner).equals(request.getString("channel")))
                .orElseThrow(() -> ApiException.unauthorized("unavailable account"));
        return refreshTokens.issueNew(user.getString("username"), owner,
                user.getString("hash_password"), user.getString("role") == null ? "user" : user.getString("role"));
    }
}
