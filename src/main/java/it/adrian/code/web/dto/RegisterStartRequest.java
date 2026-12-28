package it.adrian.code.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterStartRequest(
        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9_]{3,32}$",
                message = "username must be 3-32 chars: letters, digits or underscore")
        String username,
        @NotBlank
        @Size(min = 8, max = 128, message = "password must be 8-128 characters")
        String password,
        @NotBlank(message = "country_code is required")
        @Pattern(regexp = "^\\+\\d{1,4}$", message = "country_code must be like +39")
        String country_code,
        @NotBlank(message = "number is required")
        @Pattern(regexp = "^\\d{4,15}$", message = "number must be 4-15 digits")
        String number,
        @Email(message = "invalid email address")
        @Size(max = 254)
        String email,
        String channel,
        @Size(max = 64) String invitation,
        @Size(max = 48) String beta_version,
        boolean adult, boolean terms
) {}
