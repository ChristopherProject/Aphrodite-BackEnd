package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.web.exception.ApiException;
import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.stereotype.Service;

/**
 * One-time password issuance and verification for the password-reset flow.
 * The plaintext OTP is delivered via the chosen channel (email or SMS); a
 * hashed copy is persisted on the user document and consumed atomically on
 * success.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OtpService {

    private final UserRepository users;
    private final PasswordService passwords;
    private final MailService mail;
    private final SmsService sms;
    private final RateLimiter rateLimiter;
    private final AphroditeProperties props;

    /***
     *
     * @param username account username receiving the OTP
     * @param contact email address (when channel is EMAIL) or ignored when SMS
     *                (in which case the user's stored phone is used)
     * @param channel delivery channel
     * @throws ApiException 400 if the user does not exist, 500 on delivery failure
     */
    public void requestOtp(String username, String contact, OtpChannel channel) {
        AphroditeProperties.RateLimit limits = props.getRateLimit();
        if (!rateLimiter.tryAcquire("otp-send:" + username,
                limits.getOtpSendMaxAttempts(), limits.getOtpSendWindowMs())) {
            throw ApiException.tooMany("too many OTP requests, try again later");
        }
        Document user = users.findByUsername(username)
                .orElseThrow(() -> ApiException.badRequest("User not found."));
        String code = IdGenerator.generateOtpCode();
        users.saveOtp(username, passwords.hash(code));
        try {
            if (channel == OtpChannel.SMS) {
                String phone = user.getString("number");
                if (phone == null || phone.isBlank()) {
                    throw ApiException.badRequest("user has no phone on record for SMS delivery");
                }
                sms.send(phone, "Aphrodite reset code: " + code);
            } else {
                if (contact == null || contact.isBlank()) {
                    throw ApiException.badRequest("email is required for the EMAIL channel");
                }
                mail.sendOtp(contact, username, code);
            }
        } catch (MessagingException e) {
            log.error("OTP email failed", e);
            throw ApiException.internal("Cannot send OTP email, please check the provided email address.");
        }
    }

    /***
     *
     * @param username account username
     * @param otpCode plaintext OTP from the email or SMS
     * @param newPassword new plaintext password to set on success
     * @return true on success; false if the OTP is missing or wrong.
     */
    public boolean resetPassword(String username, String otpCode, String newPassword) {
        AphroditeProperties.RateLimit limits = props.getRateLimit();
        String rateKey = "otp-verify:" + username;
        if (!rateLimiter.tryAcquire(rateKey,
                limits.getOtpVerifyMaxAttempts(), limits.getOtpVerifyWindowMs())) {
            throw ApiException.tooMany("too many OTP attempts, try again later");
        }
        Document user = users.findByUsername(username).orElse(null);
        if (user == null) return false;
        String storedHash = user.getString("otp_code");
        if (storedHash == null) return false;
        if (!passwords.verify(otpCode, storedHash)) return false;
        rateLimiter.reset(rateKey);
        users.clearOtp(username);
        users.updatePassword(username, passwords.hash(newPassword));
        return true;
    }
}
