package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
        @NotBlank String username,
        @NotBlank String otp_code,
        @NotBlank @Size(min = 8, max = 128, message = "new_password must be 8-128 characters") String new_password
) {}
