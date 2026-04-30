package it.adrian.code.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
        @NotBlank(message = "current_password is required") String current_password,
        @NotBlank @Size(min = 8, message = "new_password must be at least 8 characters long") String new_password
) {}
