package com.example.gatewayservice;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity;

@SpringBootTest
public class GatewayAuthorizationIntegrationTest {

    @Autowired
    private ApplicationContext context;

    private WebTestClient webTestClient;

    @Value("${app.jwt.secret}")
    private String jwtSecret;

    @BeforeEach
    void setUp() {
        this.webTestClient = WebTestClient.bindToApplicationContext(context)
                .apply(springSecurity())
                .configureClient()
                .build();
    }

    private String generateToken(String subject, String email, List<String> roles, long expirationMs) {
        SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        Date now = new Date();
        Date expiry = new Date(now.getTime() + expirationMs);

        return Jwts.builder()
                .claims(Map.of("email", email, "roles", roles, "token_type", "ACCESS"))
                .subject(subject)
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key)
                .compact();
    }

    private String generateRefreshToken(String subject, long expirationMs) {
        SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        Date now = new Date();
        Date expiry = new Date(now.getTime() + expirationMs);

        return Jwts.builder()
                .claim("token_type", "REFRESH")
                .subject(subject)
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key)
                .compact();
    }

    @Test
    @DisplayName("TC_AUTH_031: Gateway allows unauthenticated access to public auth endpoints")
    void testTC_AUTH_031_PublicEndpointPermitted() {
        webTestClient.post()
                .uri("/api/users/auth/send-otp")
                .exchange()
                .expectStatus().value(status -> {
                    assert status != 401 && status != 403 : "Public endpoint must not return 401 or 403, but was " + status;
                });
    }

    @Test
    @DisplayName("TC_AUTH_032: Gateway denies unauthenticated access to Admin endpoint")
    void testTC_AUTH_032_AdminEndpointUnauthenticated() {
        webTestClient.get()
                .uri("/api/users")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("TC_AUTH_033: Gateway denies unauthenticated access to Bike endpoint")
    void testTC_AUTH_033_BikeEndpointUnauthenticated() {
        webTestClient.get()
                .uri("/api/users/bikes")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("TC_AUTH_034: User with ROLE_USER is authorized for Bike endpoints")
    void testTC_AUTH_034_RiderAuthorizedForBikes() {
        String token = generateToken("user-123", "rider@gmail.com", List.of("USER"), 1800000);

        webTestClient.get()
                .uri("/api/users/bikes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().value(status -> {
                    assert status != 401 && status != 403 : "ROLE_USER must be authorized for bike APIs, but was " + status;
                });
    }

    @Test
    @DisplayName("TC_AUTH_034B: User with ROLE_USER is authorized for PUT /api/users/profile")
    void testTC_AUTH_034B_RiderAuthorizedForProfileUpdate() {
        String token = generateToken("user-123", "rider@gmail.com", List.of("USER"), 1800000);

        webTestClient.put()
                .uri("/api/users/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().value(status -> {
                    assert status != 401 && status != 403 : "ROLE_USER must be authorized for profile update, but was " + status;
                });
    }

    @Test
    @DisplayName("TC_AUTH_035: User with ROLE_USER is forbidden from Admin endpoint")
    void testTC_AUTH_035_RiderForbiddenFromAdmin() {
        String token = generateToken("user-123", "rider@gmail.com", List.of("USER"), 1800000);

        webTestClient.get()
                .uri("/api/users")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    @DisplayName("TC_AUTH_036: User with ROLE_ADMIN is authorized for Admin endpoint")
    void testTC_AUTH_036_AdminAuthorizedForAdminEndpoint() {
        String token = generateToken("admin-999", "admin@gmail.com", List.of("ADMIN", "USER"), 1800000);

        webTestClient.get()
                .uri("/api/users")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().value(status -> {
                    assert status != 401 && status != 403 : "ROLE_ADMIN must be authorized for /api/users, but was " + status;
                });
    }

    @Test
    @DisplayName("TC_AUTH_037: User with ROLE_ADMIN is authorized for Bike endpoints")
    void testTC_AUTH_037_AdminAuthorizedForBikes() {
        String token = generateToken("admin-999", "admin@gmail.com", List.of("ADMIN"), 1800000);

        webTestClient.get()
                .uri("/api/users/bikes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().value(status -> {
                    assert status != 401 && status != 403 : "ROLE_ADMIN must be authorized for bike APIs, but was " + status;
                });
    }

    @Test
    @DisplayName("TC_AUTH_038: Gateway rejects malformed/tampered JWT signature")
    void testTC_AUTH_038_TamperedJwtRejected() {
        String validToken = generateToken("user-123", "rider@gmail.com", List.of("USER"), 1800000);
        String tamperedToken = validToken.substring(0, validToken.length() - 5) + "abcde";

        webTestClient.get()
                .uri("/api/users/bikes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedToken)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("TC_AUTH_039: Gateway rejects expired JWT")
    void testTC_AUTH_039_ExpiredJwtRejected() {
        // Expiration in the past (-10 seconds)
        String expiredToken = generateToken("user-123", "rider@gmail.com", List.of("USER"), -10000);

        webTestClient.get()
                .uri("/api/users/bikes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("TC_AUTH_040: Header spoofing prevention: Client injecting X-User-Role cannot bypass auth")
    void testTC_AUTH_040_HeaderSpoofingBlocked() {
        webTestClient.get()
                .uri("/api/users")
                .header("X-User-Role", "ROLE_ADMIN,ADMIN")
                .header("X-User-Email", "spoofed.admin@gmail.com")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("TC_AUTH_041: Gateway rejects REFRESH tokens on protected endpoints")
    void testTC_AUTH_041_RefreshTokenRejected() {
        String refreshToken = generateRefreshToken("user-123", 604800000);

        webTestClient.get()
                .uri("/api/users/bikes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshToken)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("TC_AI_042: AI chat requires auth, allows ROLE_USER, and AI doc endpoints forbid ROLE_USER")
    void testTC_AI_042_AiEndpointRbac() {
        webTestClient.post()
                .uri("/api/ai/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"hello\"}")
                .exchange()
                .expectStatus().isUnauthorized();

        String riderToken = generateToken("user-123", "rider@gmail.com", List.of("USER"), 1800000);
        webTestClient.post()
                .uri("/api/ai/chat")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"hello\"}")
                .exchange()
                .expectStatus().value(status -> {
                    assert status != 401 && status != 403 : "ROLE_USER must be allowed on /api/ai/chat, but was " + status;
                });

        webTestClient.get()
                .uri("/api/ai/doc")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                .exchange()
                .expectStatus().isForbidden();
    }
}
