package edu.pw.auth.adapters.out.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import org.junit.jupiter.api.Test;

import edu.pw.auth.config.JwtProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

class JwtServiceTest {

    private static final String SECRET = "test-secret-that-is-long-enough-for-hs256-signing";

    private final JwtService jwtService = new JwtService(properties(SECRET));

    @Test
    void accessTokenIsAcceptedOnlyAsAccessToken() {
        String token = jwtService.generateAccessToken(7L, "alice");

        assertEquals("7", jwtService.parseAccessToken(token)
                .orElseThrow()
                .getSubject());
        assertTrue(jwtService.parseRefreshToken(token)
                .isEmpty());
    }

    @Test
    void refreshTokenIsAcceptedOnlyAsRefreshToken() {
        String token = jwtService.generateRefreshToken(7L);

        assertEquals("7", jwtService.parseRefreshToken(token)
                .orElseThrow()
                .getSubject());
        assertTrue(jwtService.parseAccessToken(token)
                .isEmpty());
    }

    @Test
    void tokenWithoutTypeClaimIsRejected() {
        String untyped = Jwts.builder()
                .setSubject("7")
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();

        assertTrue(jwtService.parseAccessToken(untyped)
                .isEmpty());
        assertTrue(jwtService.parseRefreshToken(untyped)
                .isEmpty());
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        JwtService otherService = new JwtService(properties("another-secret-that-is-long-enough-for-hs256"));
        String foreign = otherService.generateAccessToken(7L, "alice");

        assertTrue(jwtService.parseAccessToken(foreign)
                .isEmpty());
    }

    private static JwtProperties properties(String secret) {
        JwtProperties props = new JwtProperties();
        props.setSecret(secret);
        props.setAccessTokenExpirationMs(60_000);
        props.setRefreshTokenExpirationMs(120_000);
        return props;
    }
}
