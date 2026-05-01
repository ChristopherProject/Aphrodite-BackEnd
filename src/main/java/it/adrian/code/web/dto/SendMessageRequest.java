package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SendMessageRequest(
        @NotBlank @Size(max = 4096, message = "message must be at most 4096 characters") String message
) {}
