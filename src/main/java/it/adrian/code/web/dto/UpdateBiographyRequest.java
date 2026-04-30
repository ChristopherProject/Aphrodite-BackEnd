package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateBiographyRequest(
        @NotBlank(message = "profile_biography is required")
        @Size(max = 280, message = "profile_biography must be at most 280 characters")
        String profile_biography
) {}
