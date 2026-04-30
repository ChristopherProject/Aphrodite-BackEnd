package it.adrian.code.web.security;

public record AuthenticatedUser(String userId, String username, String role) {}
