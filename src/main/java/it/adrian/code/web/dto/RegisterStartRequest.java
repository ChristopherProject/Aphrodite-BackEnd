package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterStartRequest(
        @NotBlank String username,
        @NotBlank @Size(min = 8, message = "too short password, please select another one") String password,
        @NotBlank(message = "country_code is required") String country_code,
        @NotBlank(message = "number is required") String number,
        String email,
        String channel
) {}
