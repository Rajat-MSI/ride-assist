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
            return list.stream().map(Object::toString).toList();
        }
        return List.of("USER");
    }

    public boolean isTokenValid(String token)
    {
        try
        {
            Claims claims = extractAllClaims(token);
            return claims.getExpiration().after(new Date());
        }
        catch (Exception e)
        {
            return false;
        }
    }
}
