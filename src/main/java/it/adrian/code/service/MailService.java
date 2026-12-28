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
 * Verification codes for registration, sign-in, account changes and recovery.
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
     * @param otpCode plaintext code to deliver to the registered address
     * @throws MessagingException when SMTP delivery fails
     */
    public void sendOtp(String toEmail, String username, String otpCode) throws MessagingException {
        String body = "Your Aphrodite verification code is " + otpCode
                + ".\n\nAccount: " + username + "\nIf you did not request this code, you can ignore this email.";
        MimeMessage message = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
        helper.setFrom(new InternetAddress(fromAddress));
        helper.setTo(toEmail);
        helper.setSubject("Aphrodite verification code");
        helper.setText(body, false);
        mailSender.send(message);
    }
}
