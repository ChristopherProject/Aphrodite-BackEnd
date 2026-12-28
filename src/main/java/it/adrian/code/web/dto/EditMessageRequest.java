package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EditMessageRequest(
        @NotBlank @Size(max = it.adrian.code.service.ChatEnvelopeService.MAX_LENGTH) String message_content
) {}
