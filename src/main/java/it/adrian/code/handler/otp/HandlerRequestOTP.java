package it.adrian.code.handler.otp;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import it.adrian.code.util.database.Config;
import it.adrian.code.util.database.Querys;
import it.adrian.code.util.encryption.Encryption;
import it.adrian.code.util.json.JSON;
import it.adrian.code.util.math.MathUtil;
import it.adrian.code.util.web.Requests;

import it.adrian.code.Main;

import javax.mail.*;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeBodyPart;
import javax.mail.internet.MimeMessage;
import javax.mail.internet.MimeMultipart;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

public class HandlerRequestOTP implements HttpHandler {

    @Override
    public void handle(HttpExchange t) throws IOException {
        Requests.corsSettings(t);

        if (!t.getRequestMethod().equalsIgnoreCase("POST")) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.METHOD_NOT_ALLOWED, "Invalid request method. Expected POST.");
            return;
        }

        String requestBody = readBody(t.getRequestBody());
        if (requestBody.isEmpty()) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.BAD_REQUEST, "Request body is empty.");
            return;
        }

        JsonNode body = JSON.parseStringToJson(requestBody);
        String username = body.has("username") ? body.get("username").asText() : null;
        String email = body.has("email") ? body.get("email").asText() : null;

        if (username == null || username.isEmpty() || email == null || email.isEmpty()) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.BAD_REQUEST, "username and email are required.");
            return;
        }

        if (Querys.findUserByUsername(username) == null) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.BAD_REQUEST, "User not found.");
            return;
        }

        String otpCode = MathUtil.generateOTPCode();
        String hashedOTP = Encryption.encryptPassword(otpCode);

        if (!Querys.saveOTPCode(username, hashedOTP)) {
            Requests.sendUnauthorizedResponse(t, Requests.RESPONSES.INTERNAL_SERVER_ERROR, "Cannot save OTP code, please try again.");
            return;
        }

        String responseJson;
        try {
            sendOTP(username, otpCode, email);
            responseJson = "{\"success\": \"OTP code sent to " + email + "\"}";
        } catch (MessagingException e) {
            responseJson = "{\"error\": \"Cannot send OTP email, please check the provided email address.\"}";
        }

        Headers responseHeaders = t.getResponseHeaders();
        responseHeaders.set("User-Agent", Config.CUSTOM_USER_AGENT);
        responseHeaders.set("Content-Type", "application/json");
        responseHeaders.set("Access-Control-Allow-Origin", Config.CORS_ORIGIN_PROTECTION);
        byte[] responseBytes = responseJson.getBytes(StandardCharsets.UTF_8);
        t.sendResponseHeaders(200, responseBytes.length);
        try (OutputStream os = t.getResponseBody()) {
            os.write(responseBytes);
        }
    }

    private String readBody(InputStream is) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            int c;
            while ((c = reader.read()) != -1) sb.append((char) c);
        }
        return sb.toString();
    }

    public static void sendOTP(String username, String otpCode, String userMail) throws MessagingException {
        String body = username + " your otp code is " + otpCode + ", if you didn't request a password reset, ignore this email!";
        String smtpHost = Main.getConfiguration().getString("smtp_host");
        String smtpPort = Main.getConfiguration().getString("smtp_port");
        String smtpEmail = Main.getConfiguration().getString("smtp_email");
        String smtpPassword = Main.getConfiguration().getString("smtp_password");

        Properties prop = new Properties();
        prop.put("mail.smtp.auth", "true");
        prop.put("mail.smtp.host", smtpHost);
        prop.put("mail.smtp.port", smtpPort);
        prop.put("mail.smtp.starttls.enable", "true");
        prop.put("mail.smtp.ssl.trust", smtpHost);
        prop.put("mail.smtp.ssl.protocols", "TLSv1.2");
        prop.put("mail.smtp.connectiontimeout", "5000");
        prop.put("mail.smtp.timeout", "10000");

        Session session = Session.getInstance(prop, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(smtpEmail, smtpPassword);
            }
        });

        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress(smtpEmail));
        message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(userMail));
        message.setSubject("Aphrodite Password Reset");
        MimeBodyPart mimeBodyPart = new MimeBodyPart();
        mimeBodyPart.setContent(body, "text/html; charset=utf-8");
        Multipart multipart = new MimeMultipart();
        multipart.addBodyPart(mimeBodyPart);
        message.setContent(multipart);
        Transport.send(message);
    }
}
