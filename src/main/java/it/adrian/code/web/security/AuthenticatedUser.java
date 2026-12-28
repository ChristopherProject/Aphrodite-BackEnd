package it.adrian.code.web.security;

import com.fasterxml.jackson.annotation.JsonIgnore;

public record AuthenticatedUser(String userId, String username, String role, @JsonIgnore String sessionId) {
    public AuthenticatedUser(String userId, String username, String role) {
        this(userId, username, role, null);
    }
}
