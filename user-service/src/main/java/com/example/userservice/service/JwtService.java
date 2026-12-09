package com.example.userservice.service;

import com.example.userservice.model.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class JwtService
{
    private final SecretKey key;
    private final long accessTokenExpirationMs;
    private final long refreshTokenExpirationMs;

    public JwtService(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.access-token-expiration-ms}") long accessTokenExpirationMs,
            @Value("${app.jwt.refresh-token-expiration-ms}") long refreshTokenExpirationMs)
    {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTokenExpirationMs = accessTokenExpirationMs;
        this.refreshTokenExpirationMs = refreshTokenExpirationMs;
    }

    public String generateAccessToken(User user)
    {
        List<String> roles = (user.getRole() != null && !user.getRole().isEmpty()) ? user.getRole().stream()
                .map(Enum::name).toList() : List.of("USER");

        Map<String, Object> claims = new HashMap<>();
        claims.put("email", user.getEmail());
        if(user.getPhone() != null)
        {
            claims.put("phone",user.getPhone());
        }
        claims.put("roles",roles);
        claims.put("token_type","ACCESS");

        Date now = new Date();
        Date expiry = new Date(now.getTime() + accessTokenExpirationMs);

        return Jwts.builder()
                .claims(claims)
                .subject(user.getId())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key)
                .compact();
    }

    public String generateRefreshToken(User user)
    {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + refreshTokenExpirationMs);

        return Jwts.builder()
                .claim("token_type","REFRESH")
                .subject(user.getId())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key)
                .compact();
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

    public String extractEmail(String token)
    {
        return extractAllClaims(token).get("email", String.class);
    }

    public boolean isTokenValid(String token)
    {
        try
        {
            Claims claims = extractAllClaims(token);
            Date expiration = claims.getExpiration();
            return expiration != null && expiration.after(new Date());
        }
        catch (Exception e)
        {
            return false;
        }
    }

    public boolean isRefreshTokenValid(String token)
    {
        try
        {
            Claims claims = extractAllClaims(token);
            String tokenType = claims.get("token_type", String.class);
            Date expiration = claims.getExpiration();
            String subject = claims.getSubject();
            return "REFRESH".equals(tokenType)
                    && expiration != null && expiration.after(new Date())
                    && subject != null && !subject.isBlank();
        }
        catch (Exception e)
        {
            return false;
        }
    }

    public int getAccessTokenExpirationSeconds()
    {
        return (int) (accessTokenExpirationMs / 1000);
    }

    public int getRefreshTokenExpirationSeconds()
    {
        return (int) (refreshTokenExpirationMs / 1000);
    }
}
