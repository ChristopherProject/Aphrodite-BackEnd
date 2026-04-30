package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;

public record RegisterConfirmRequest(
        @NotBlank String challenge_id,
        @NotBlank String otp_code
) {}
