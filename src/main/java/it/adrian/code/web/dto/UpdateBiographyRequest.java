package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;

public record UpdateBiographyRequest(
        @NotBlank(message = "profile_biography is required") String profile_biography
) {}
