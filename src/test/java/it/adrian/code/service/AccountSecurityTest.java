package it.adrian.code.service;

import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.PendingLoginRepository;
import it.adrian.code.repository.UserRepository;
import it.adrian.code.web.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.UUID;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountSecurityTest {
    private final UserRepository users = mock(UserRepository.class);
    private final PendingLoginRepository pending = mock(PendingLoginRepository.class);
    private final MailService mail = mock(MailService.class);
    private final SmsService sms = mock(SmsService.class);
    private final PasswordService passwords = mock(PasswordService.class);
    private final RefreshTokenService sessions = mock(RefreshTokenService.class);
    private final AphroditeProperties props = new AphroditeProperties();
    private final RateLimiter rate = new RateLimiter();
    private final OtpService recovery = new OtpService(users, passwords, sessions, mail, sms, rate, props);
    private final TwoFactorService factor = new TwoFactorService(users, pending, passwords,
            mail, sms, sessions, rate, props, new TotpService(UUID.randomUUID().toString()));
    private final Document user = new Document("_id", "42").append("username", "Alice")
            .append("hash_password", "hash").append("recovery_email", "alice@example.test");

    @Test
    void currentPasswordIsRequiredForAccountActions() {
        when(users.findById("42")).thenReturn(Optional.of(user));
        AccountSecurity security = new AccountSecurity(users, passwords, rate, props);
        assertThrows(ApiException.class, () -> security.confirm("42", "wrong"));
        when(passwords.verify("correct", "hash")).thenReturn(true);
        assertEquals(user, security.confirm("42", "correct"));
        user.put("deleting", new Date());
        assertThrows(ApiException.class, () -> security.confirm("42", "correct"));
    }

    @Test
    void recoveryDeliversOnlyToTheRegisteredDestinationAndExpires() throws Exception {
        when(users.findByUsername("Alice")).thenReturn(Optional.of(user));
        recovery.requestOtp("Alice", "other@example.test", OtpChannel.EMAIL);
        recovery.requestOtp("Alice", null, OtpChannel.SMS);
        verifyNoInteractions(mail, sms);
        when(passwords.hash(anyString())).thenReturn("hash");
        recovery.requestOtp("Alice", "ALICE@example.test", OtpChannel.EMAIL);
        verify(mail).sendOtp(eq("alice@example.test"), eq("Alice"), anyString());
        verify(users).saveOtp(eq("42"), eq("hash"), argThat(expiry -> expiry.after(new Date())));
        user.put("otp_code", "hashed");
        user.put("otp_expires_at", new Date(0));
        when(passwords.verify("code", "hashed")).thenReturn(true);
        assertFalse(recovery.resetPassword("Alice", "code", "fresh password"));
        user.put("otp_expires_at", new Date(System.currentTimeMillis() + 30000));
        when(users.resetPassword("42", "hashed", "hash")).thenReturn(true, false);
        assertTrue(recovery.resetPassword("Alice", "code", "fresh password"));
        assertFalse(recovery.resetPassword("Alice", "code", "fresh password"));
        verify(sessions, times(1)).revokeAllForUser("42");
    }

    @Test
    void configurationCodeCannotStartSessionOrApplyToDifferentSession() {
        var request = new Document("user_id", "42").append("channel", "email")
                .append("purpose", "configure").append("session_id", "this")
                .append("otp_hash", "hash").append("enabled", true);
        when(pending.findById("id")).thenReturn(Optional.of(request));
        when(passwords.verify("code", "hash")).thenReturn(true);
        when(pending.consume("id")).thenReturn(true, false);
        when(users.getTwoFactor("42")).thenReturn(new Document("enabled", false));
        assertThrows(ApiException.class, () -> factor.redeemChallenge("id", "code"));
        assertThrows(ApiException.class, () -> factor.finishConfiguration("42", "other", "id", "code"));
        assertTrue(factor.finishConfiguration("42", "this", "id", "code"));
        assertThrows(ApiException.class, () -> factor.finishConfiguration("42", "this", "id", "code"));
        verify(users, times(1)).setTwoFactor("42", true, "email");
        verifyNoInteractions(sessions);
    }

    @Test
    void archiveAndDeviceLabelNeverExposeRawState() {
        user.append("otp_code", "secret").append("password_token", "secret")
                .append("privacy", new Document("calls", "friends").append("nestedSecret", "secret"));
        var result = AccountArchive.profile(user);
        assertFalse(result.toJson().contains("secret"));
        assertFalse(result.containsKey("hash_password"));
        assertEquals("alice@example.test", result.getString("recovery_email"));
        assertEquals("Chrome · Android", RefreshTokenService.device("Android secret Chrome/1234"));
    }
}
