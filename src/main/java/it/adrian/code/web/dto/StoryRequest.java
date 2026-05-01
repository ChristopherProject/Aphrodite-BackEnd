package it.adrian.code.web.dto;

import jakarta.validation.constraints.Size;

public record StoryRequest(
        @Size(max = 512, message = "caption must be at most 512 characters") String caption
) {}
