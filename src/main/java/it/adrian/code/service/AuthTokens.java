package it.adrian.code.service;

/**
 * Pair of tokens returned by every successful login flow (password + 2FA, QR
 * approval, refresh). The short-lived JWT is used as the session bearer; the
 * long-lived refresh token is rotated to mint the next JWT.
 */
public record AuthTokens(String authToken, String refreshToken) {}
