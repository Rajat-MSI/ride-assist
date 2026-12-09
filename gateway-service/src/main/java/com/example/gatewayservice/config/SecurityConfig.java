package com.example.gatewayservice.config;

import com.example.gatewayservice.filter.AiRateLimitFilter;
import com.example.gatewayservice.filter.JwtAuthenticationFilter;
import com.example.gatewayservice.util.JwtUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig
{
    @Autowired
    private JwtUtil jwtUtil;

    @Value("${app.security.internal-gateway-secret:}")
    private String internalGatewaySecret;

    @Value("${app.rate-limit.ai.max-requests:20}")
    private int aiRateLimitMaxRequests;

    @Value("${app.rate-limit.ai.window-seconds:60}")
    private long aiRateLimitWindowSeconds;

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http)
    {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .authorizeExchange(exchanges -> exchanges
                        // Browser CORS preflight requests
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()

                        // Public authentication & OTP endpoints in user-service
                        .pathMatchers("/api/users/auth/**").permitAll()

                        // User Profile & Bike APIs: Authorized for both regular Riders (USER) and Admins (ADMIN)
                        .pathMatchers(HttpMethod.PUT, "/api/users/profile").hasAnyRole("USER", "ADMIN")
                        .pathMatchers("/api/users/bikes/**").hasAnyRole("USER", "ADMIN")
                        .pathMatchers("/api/users/bikes").hasAnyRole("USER", "ADMIN")

                        // User Service Admin APIs: Restricted to ADMIN only
                        .pathMatchers(HttpMethod.GET, "/api/users").hasRole("ADMIN")
                        .pathMatchers(HttpMethod.GET, "/api/users/{phone}").hasRole("ADMIN")

                        // AI Service Chat & Admin APIs
                        .pathMatchers("/api/ai/chat", "/api/ai/chat/**").hasAnyRole("USER", "ADMIN")
                        .pathMatchers("/api/ai/**").hasRole("ADMIN")

                        // Any other endpoint fallback requires ADMIN role
                        .anyExchange().hasRole("ADMIN")
                )
                .addFilterAt(new JwtAuthenticationFilter(jwtUtil, internalGatewaySecret), SecurityWebFiltersOrder.AUTHENTICATION)
                .addFilterAfter(new AiRateLimitFilter(aiRateLimitMaxRequests, aiRateLimitWindowSeconds), SecurityWebFiltersOrder.AUTHORIZATION)
                .build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource()
    {
        CorsConfiguration corsConfiguration = new CorsConfiguration();
        corsConfiguration.setAllowedOriginPatterns(List.of("http://localhost:*", "http://127.0.0.1:*"));
        corsConfiguration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        corsConfiguration.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        corsConfiguration.setExposedHeaders(List.of("X-Conversation-Id"));
        corsConfiguration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", corsConfiguration);
        return source;
    }
}
