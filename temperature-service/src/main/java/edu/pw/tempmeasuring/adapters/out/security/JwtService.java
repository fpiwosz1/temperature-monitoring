package edu.pw.tempmeasuring.adapters.out.security;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Optional;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

@Singleton
public class JwtService {

    static final String TOKEN_TYPE_CLAIM = "type";
    static final String ACCESS_TOKEN_TYPE = "access";

    private final Key key;

    public JwtService(@Value("${jwt.secret}") String secret) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public Optional<Claims> parseAccessToken(String token) {
        try {
            Claims claims = Jwts.parserBuilder()
                    .setSigningKey(key)
                    .build()
                    .parseClaimsJws(token)
                    .getBody();
            return Optional.of(claims)
                    .filter(c -> ACCESS_TOKEN_TYPE.equals(c.get(TOKEN_TYPE_CLAIM)));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
