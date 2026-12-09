package com.example.gatewayservice.filter;

import com.example.gatewayservice.util.JwtUtil;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class JwtAuthenticationFilterTest
{
    private static final String JWT_SECRET = "RideAssistSecretKeyForTestingJwtTokenGenerationAndValidation2026!";
    private static final String GATEWAY_SECRET = "TestGatewaySecret2026!";

    @Test
    void stripsSpoofedHeadersAndInternalSecretOnUnauthenticatedRequest()
    {
        JwtUtil jwtUtil = new JwtUtil(JWT_SECRET);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, GATEWAY_SECRET);

        MockServerHttpRequest request = MockServerHttpRequest.get("/api/users/auth/send-otp")
                .header("X-User-Email", "spoofed@evil.com")
                .header("X-User-Role", "ROLE_ADMIN")
                .header(JwtAuthenticationFilter.INTERNAL_GATEWAY_SECRET_HEADER, "spoofed-secret")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        WebFilterChain chain = ex -> {
            forwarded.set(ex);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        HttpHeaders headers = forwarded.get().getRequest().getHeaders();
        assertNull(headers.getFirst("X-User-Email"));
        assertNull(headers.getFirst("X-User-Role"));
        assertNull(headers.getFirst(JwtAuthenticationFilter.INTERNAL_GATEWAY_SECRET_HEADER));
    }

    @Test
    void replacesSpoofedInternalSecretWithConfiguredSecretOnValidJwt()
    {
        JwtUtil jwtUtil = new JwtUtil(JWT_SECRET);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, GATEWAY_SECRET);

        SecretKey key = Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8));
        String token = Jwts.builder()
                .claims(Map.of("email", "rider@test.com", "phone", "9876543210", "roles", List.of("USER"), "token_type", "ACCESS"))
                .subject("uid-42")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 600_000))
                .signWith(key)
                .compact();

        MockServerHttpRequest request = MockServerHttpRequest.post("/api/ai/chat")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("X-User-Email", "spoofed@evil.com")
                .header(JwtAuthenticationFilter.INTERNAL_GATEWAY_SECRET_HEADER, "wrong-secret")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        WebFilterChain chain = ex -> {
            forwarded.set(ex);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        HttpHeaders headers = forwarded.get().getRequest().getHeaders();
        assertEquals("uid-42", headers.getFirst("X-User-Id"));
        assertEquals("rider@test.com", headers.getFirst("X-User-Email"));
        assertEquals("9876543210", headers.getFirst("X-User-Phone"));
        assertEquals("ROLE_USER", headers.getFirst("X-User-Role"));
        assertEquals(GATEWAY_SECRET, headers.getFirst(JwtAuthenticationFilter.INTERNAL_GATEWAY_SECRET_HEADER));
    }
}
