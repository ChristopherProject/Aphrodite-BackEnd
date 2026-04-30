package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PendingLoginRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.web.exception.ApiException;
import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.stereotype.Service;

/**
 * Opt-in second-factor for login. When a user enables 2FA from /settings
 * their successful password check produces a {@code pending_logins} challenge
 * and an OTP delivered via the chosen channel; the JWT is only issued after
 * the OTP is verified.
 */
@Slf4j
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

    /***
     *
     * @param userId account id
     * @return true when the user opted into 2FA on login.
     */
    public boolean isEnabled(String userId) {
        return Boolean.TRUE.equals(users.getTwoFactor(userId).getBoolean("enabled"));
    }

    /***
     *
     * @param userId account id
     * @return preferred OTP channel ({@link OtpChannel#EMAIL} default).
     */
    public OtpChannel preferredChannel(String userId) {
        return OtpChannel.from(users.getTwoFactor(userId).getString("channel"));
    }

    /***
     *
     * @param userId target account
     * @param enabled true to enable 2FA, false to disable
     * @param channel preferred OTP channel ("email" or "sms")
     */
    public void configure(String userId, boolean enabled, String channel) {
        users.setTwoFactor(userId, enabled, OtpChannel.from(channel).name().toLowerCase());
    }

    /***
     *
     * @param user the freshly password-authenticated user document
     * @return challenge id to be redeemed at {@code /api/login/2fa}.
     */
    public String startChallenge(Document user) {
        String otp = IdGenerator.generateOtpCode();
        String userId = user.getString("_id");
        String challengeId = pending.create(userId, passwords.hash(otp), props.getJwt().getLogin2faTtlSeconds());
        OtpChannel channel = preferredChannel(userId);
        try {
            if (channel == OtpChannel.SMS) {
                sms.send(user.getString("number"), "Aphrodite login code: " + otp);
            } else {
                String email = user.getString("recovery_email");
                if (email == null || email.isBlank()) {
                    pending.consume(challengeId);
                    throw ApiException.badRequest("no email on file for 2FA delivery");
                }
                mail.sendOtp(email, user.getString("username"), otp);
            }
        } catch (MessagingException e) {
            log.error("2FA OTP delivery failed", e);
            pending.consume(challengeId);
            throw ApiException.internal("Cannot deliver 2FA code, please try again.");
        }
        return challengeId;
    }

    /***
     *
     * @param challengeId challenge id returned by {@link #startChallenge}
     * @param otpCode plaintext OTP from email or SMS
     * @return fresh access + refresh tokens for the user.
     * @throws ApiException 401 on missing/expired challenge or wrong OTP.
     */
    public AuthTokens redeemChallenge(String challengeId, String otpCode) {
        AphroditeProperties.RateLimit limits = props.getRateLimit();
        String rateKey = "2fa-verify:" + challengeId;
        if (!rateLimiter.tryAcquire(rateKey,
                limits.getOtpVerifyMaxAttempts(), limits.getOtpVerifyWindowMs())) {
            throw ApiException.tooMany("too many OTP attempts on this challenge");
        }
        Document doc = pending.findById(challengeId)
                .orElseThrow(() -> ApiException.unauthorized("login challenge not found or expired"));
        if (!passwords.verify(otpCode, doc.getString("otp_hash"))) {
            throw ApiException.unauthorized("invalid OTP code");
        }
        rateLimiter.reset(rateKey);
        pending.consume(challengeId);
        String userId = doc.getString("user_id");
        Document user = users.findById(userId)
                .orElseThrow(() -> ApiException.unauthorized("user no longer exists"));
        String role = user.getString("role") == null ? "user" : user.getString("role");
        return refreshTokens.issueNew(user.getString("username"), userId,
                user.getString("hash_password"), role);
    }
}
