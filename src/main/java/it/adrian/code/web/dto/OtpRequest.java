package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;

public record OtpRequest(
        @NotBlank String username,
        String email,
        String channel
) {}
