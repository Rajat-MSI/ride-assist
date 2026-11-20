package com.example.gatewayservice.config;

import com.example.gatewayservice.filter.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig
{
    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http)
    {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults())
                .authorizeExchange(exchanges -> exchanges
                        // Public authentication & OTP endpoints in user-service
                        .pathMatchers("/api/users/auth/**").permitAll()

                        // Public actuator and discovery
                        .pathMatchers("/actuator/**", "/eureka/**").permitAll()

                        // Bike APIs: Authorized for both regular Riders (USER) and Admins (ADMIN)
                        .pathMatchers("/api/users/bikes/**").hasAnyRole("USER", "ADMIN")
                        .pathMatchers("/api/users/bikes").hasAnyRole("USER", "ADMIN")

                        // User Service Admin APIs: Restricted to ADMIN only
                        .pathMatchers(HttpMethod.GET, "/api/users").hasRole("ADMIN")
                        .pathMatchers(HttpMethod.GET, "/api/users/{phone}").hasRole("ADMIN")

                        // AI Service Manual Ingestion & Status APIs: Restricted to ADMIN only
                        .pathMatchers("/api/ai/**").hasRole("ADMIN")

                        // Any other endpoint fallback requires ADMIN role
                        .anyExchange().hasRole("ADMIN")
                )
                .addFilterAt(jwtAuthenticationFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }
}
