package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PendingRegistrationRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.util.IdGenerator;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.stereotype.Service;

/**
 * Two-step OTP-gated registration. Step 1 stores a pending challenge and
 * delivers the OTP via the chosen channel (email or SMS). Step 2 verifies the
 * OTP and materialises the user. On confirm we mint both an access JWT and a
 * brand-new refresh-token family.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RegistrationService {

    private final PendingRegistrationRepository pending;
    private final GardenSurvey garden;
    private final GardenInvitations invites;
    private final BetaPolicy policy;

    public BetaPolicy.Notice notice() { return policy.notice(); }

    public boolean invitationRequired() { return invites.active(); }

    public String startWithInterests(String username, String password, String countryCode, String number,
                                     String email, OtpChannel channel, String interests, String invitation,
                                     String version, boolean adult, boolean terms) {
        var choices = interests.isBlank() ? java.util.List.<String>of()
                : GardenService.topics(java.util.Arrays.asList(interests.split(",", -1)));
        String id = start(username, password, countryCode, number, email, channel, invitation, version, adult, terms);
        if (!choices.isEmpty()) pending.preferences(id, choices);
        return id;
    }

    public record SignUp(AuthTokens tokens, boolean hasInterests) {}
    private final UserRepository users;
    private final PasswordService passwords;
    private final MailService mail;
    private final SmsService sms;
    private final RefreshTokenService refreshTokens;
    private final RateLimiter rateLimiter;
    private final AphroditeProperties props;

    /***
     *
     * @param username desired username (must be unique)
     * @param password plaintext password (length-validated by the DTO)
     * @param countryCode dialing prefix (e.g. {@code +39})
     * @param number national phone digits
     * @param email recipient email — required for {@link OtpChannel#EMAIL}
     * @param channel delivery channel for the OTP
     * @return challenge id the caller passes to {@link #confirm}.
     */
    public String start(String username, String password, String countryCode, String number,
                        String email, OtpChannel channel, String invitation,
                        String version, boolean adult, boolean terms) {
        Document receipt = policy.accept(version, adult, terms);
        if (channel == OtpChannel.SMS && !sms.available()) throw ApiException.badRequest("SMS unavailable");
        if (receipt != null && (!username.matches("[a-zA-Z0-9_]{3,32}") ||
                password.length() < 8 || password.length() > 128 || password.isBlank() ||
                !countryCode.matches("[+][0-9]{1,4}") || !number.matches("[0-9]{4,15}") ||
                (email != null && email.length() > 254))) throw ApiException.badRequest("invalid registration details");
        String ticket = invites.check(invitation);
        if (users.existsByUsername(username)) {
            throw ApiException.badRequest("this username is already taken");
        }
        if (channel == OtpChannel.EMAIL && (email == null || email.isBlank())) {
            throw ApiException.badRequest("email is required for the EMAIL channel");
        }
        String fullPhone = countryCode + number;
        AphroditeProperties.RateLimit limits = props.getRateLimit();
        if (!rateLimiter.tryAcquire("register-send:" + fullPhone,
                limits.getOtpSendMaxAttempts(), limits.getOtpSendWindowMs())) {
            throw ApiException.tooMany("too many registration attempts for this number, try later");
        }
        String otp = IdGenerator.generateOtpCode();
        String challengeId = pending.create(
                username, passwords.hash(password), fullPhone,
                channel == OtpChannel.EMAIL ? email.strip() : "", passwords.hash(otp), props.getRegistration().getOtpTtlSeconds(), receipt);
        if (ticket != null) pending.invitation(challengeId,ticket);
        try {
            if (channel == OtpChannel.SMS) {
                sms.send(fullPhone, "Aphrodite registration code: " + otp);
            } else {
                mail.sendOtp(email, username, otp);
            }
        } catch (MessagingException | ApiException e) {
            log.error("Registration OTP delivery failed");
            pending.consume(challengeId);
            throw e instanceof ApiException ae ? ae
                    : ApiException.internal("Cannot send registration OTP, please verify the contact you provided.");
        }
        return challengeId;
    }

    /***
     *
     * @param challengeId id returned by {@link #start}
     * @param otpCode plaintext code received via email or SMS
     * @return access + refresh tokens for the freshly created account.
     */
    public AuthTokens confirm(String challengeId, String otpCode) {
        return confirmWeb(challengeId, otpCode).tokens();
    }

    public SignUp confirmWeb(String challengeId, String otpCode) {
        AphroditeProperties.RateLimit limits = props.getRateLimit();
        String rateKey = "register-verify:" + challengeId;
        if (!rateLimiter.tryAcquire(rateKey,
                limits.getOtpVerifyMaxAttempts(), limits.getOtpVerifyWindowMs())) {
            throw ApiException.tooMany("too many OTP attempts on this challenge");
        }
        Document doc = pending.findById(challengeId)
                .orElseThrow(() -> ApiException.badRequest("registration challenge not found or expired"));
        Document receipt = doc.get("beta_agreement",Document.class);
        policy.verify(receipt);
        Object expires = doc.get("expires_at");
        if (expires instanceof java.util.Date d && d.getTime() / 1000 < TimeUtil.nowSeconds()) {
            pending.consume(challengeId);
            throw ApiException.badRequest("registration challenge expired");
        }
        if (!passwords.verify(otpCode, doc.getString("otp_hash"))) {
            throw ApiException.badRequest("invalid OTP code");
        }
        rateLimiter.reset(rateKey);
        String username = doc.getString("username");
        if (users.existsByUsername(username)) {
            pending.consume(challengeId);
            throw ApiException.badRequest("this username is already taken");
        }
        if (!pending.consume(challengeId)) throw ApiException.badRequest("registration already completed");
        invites.redeem(doc.getString("garden_ticket"));
        String userId = users.createUser(username, doc.getString("number"), doc.getString("hash_password"), receipt);
        String email = doc.getString("email");
        if (email != null && !email.isBlank()) {
            users.setRecoveryEmail(userId, email);
        }
        users.verifyContact(userId, email == null || email.isBlank() ? "sms" : "email");
        var interests = GardenService.ids(doc,"garden_interests");
        if (!interests.isEmpty()) users.initialInterests(userId, interests);
        garden.enroll(userId,System.currentTimeMillis());
        return new SignUp(refreshTokens.issueNew(username, userId, doc.getString("hash_password"), "user"),
                invites.active() || !interests.isEmpty());
    }
}
