package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
        @NotBlank String username,
        @NotBlank String otp_code,
        @NotBlank @Size(min = 8, message = "new_password must be at least 8 characters long") String new_password
) {}
