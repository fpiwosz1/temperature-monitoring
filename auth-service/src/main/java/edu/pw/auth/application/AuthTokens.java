package edu.pw.auth.application;

public record AuthTokens(
        String accessToken,
        String refreshToken,
        long accessTokenExpiresInMs
) {}
