package it.adrian.code.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

/**
 * Outbound email (currently only OTP delivery for password reset).
 */
@Service
@RequiredArgsConstructor
public class MailService {

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username}")
    private String fromAddress;

    /***
     *
     * @param toEmail recipient address (the user's mailbox)
     * @param username display name interpolated in the email body
     * @param otpCode plaintext code to send (already saved hashed in the DB)
     * @throws MessagingException when SMTP delivery fails
     */
    public void sendOtp(String toEmail, String username, String otpCode) throws MessagingException {
        String body = username + " your otp code is " + otpCode
                + ", if you didn't request a password reset, ignore this email!";
        MimeMessage message = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
        helper.setFrom(new InternetAddress(fromAddress));
        helper.setTo(toEmail);
        helper.setSubject("Aphrodite Password Reset");
        helper.setText(body, true);
        mailSender.send(message);
    }
}
