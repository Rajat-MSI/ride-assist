package com.example.gatewayservice.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;

@Component
public class JwtUtil
{
    private final SecretKey key;

    public JwtUtil(@Value("${app.jwt.secret}") String secret)
    {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public Claims extractAllClaims(String token)
    {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public String extractUserId(String token)
    {
        return extractAllClaims(token).getSubject();
    }

    public String extractPhone(String token)
    {
        return extractAllClaims(token).get("phone", String.class);
    }

    public String extractEmail(String token)
    {
        return extractAllClaims(token).get("email", String.class);
    }

    public List<String> extractRole(String token)
    {
        Claims claims = extractAllClaims(token);

        Object roleObject = claims.get("roles");
        if (roleObject instanceof List<?> list)
        {
            return list.stream()
                    .filter(Objects::nonNull)
                    .map(Object::toString)
                    .filter(r -> !r.isBlank())
                    .toList();
        }
        return Collections.emptyList();
    }

    public boolean isTokenValid(String token)
    {
        try
        {
            Claims claims = extractAllClaims(token);
            String tokenType = claims.get("token_type",String.class);
            Date expiration = claims.getExpiration();
            Object roles = claims.get("roles");

            boolean hasValidType = "ACCESS".equals(tokenType);
            boolean notExpired = expiration != null && expiration.after(new Date());
            boolean hasRoles = roles instanceof List<?> list && list.stream().anyMatch(Objects::nonNull);

            return hasValidType && notExpired && hasRoles;
        }
        catch (Exception e)
        {
            return false;
        }
    }
}
