package edu.pw.tempmeasuring.adapters.out.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import org.junit.jupiter.api.Test;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

class JwtServiceTest {

    private static final String SECRET = "test-secret-that-is-long-enough-for-hs256-signing";

    private final JwtService jwtService = new JwtService(SECRET);

    @Test
    void accessTokenIsAccepted() {
        String token = tokenBuilder().claim("type", "access")
                .compact();

        assertEquals("7", jwtService.parseAccessToken(token)
                .orElseThrow()
                .getSubject());
    }

    @Test
    void refreshTokenIsRejected() {
        String token = tokenBuilder().claim("type", "refresh")
                .compact();

        assertTrue(jwtService.parseAccessToken(token)
                .isEmpty());
    }

    @Test
    void tokenWithoutTypeClaimIsRejected() {
        assertTrue(jwtService.parseAccessToken(tokenBuilder().compact())
                .isEmpty());
    }

    private static JwtBuilder tokenBuilder() {
        return Jwts.builder()
                .setSubject("7")
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256);
    }
}
