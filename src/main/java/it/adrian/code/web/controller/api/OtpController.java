package it.adrian.code.web.controller.api;

import it.adrian.code.service.OtpChannel;
import it.adrian.code.service.OtpService;
import it.adrian.code.web.dto.OtpRequest;
import it.adrian.code.web.dto.ResetPasswordRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Public OTP endpoints for the password-reset flow. Both routes are excluded
 * from the JWT filter — the user obviously has no token at this point. The
 * OTP can be delivered via email or SMS depending on {@code channel}.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class OtpController {

    private final OtpService otp;

    /***
     *
     * @param body validated request payload (username + email + optional channel)
     * @return success message with the destination used for delivery.
     */
    @PostMapping("/requestOTP")
    public ResponseEntity<Map<String, Object>> requestOtp(@Valid @RequestBody OtpRequest body) {
        OtpChannel channel = OtpChannel.from(body.channel());
        otp.requestOtp(body.username(), body.email(), channel);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", "OTP code sent via " + channel.name().toLowerCase());
        response.put("channel", channel.name().toLowerCase());
        return ResponseEntity.ok(response);
    }

    /***
     *
     * @param body validated payload (username + otp_code + new_password)
     * @return success when the password was rotated, error otherwise.
     */
    @PostMapping("/resetPassword")
    public ResponseEntity<Map<String, Object>> resetPassword(@Valid @RequestBody ResetPasswordRequest body) {
        boolean ok = otp.resetPassword(body.username(), body.otp_code(), body.new_password());
        Map<String, Object> response = new LinkedHashMap<>();
        if (ok) {
            response.put("success", "password reset for account " + body.username());
        } else {
            response.put("error", "invalid OTP code or username");
        }
        return ResponseEntity.ok(response);
    }
}
