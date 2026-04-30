package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;

public record EditMessageRequest(
        @NotBlank String message_content
) {}
