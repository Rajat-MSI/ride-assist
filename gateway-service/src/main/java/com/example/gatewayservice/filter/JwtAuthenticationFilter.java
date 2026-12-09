package com.example.gatewayservice.filter;

import com.example.gatewayservice.util.JwtUtil;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Locale;

public class JwtAuthenticationFilter implements WebFilter
{
    public static final String INTERNAL_GATEWAY_SECRET_HEADER = "X-Internal-Gateway-Secret";

    private final JwtUtil jwtUtil;
    private final String internalGatewaySecret;

    public JwtAuthenticationFilter(JwtUtil jwtUtil)
    {
        this(jwtUtil, "");
    }

    public JwtAuthenticationFilter(JwtUtil jwtUtil, String internalGatewaySecret)
    {
        this.jwtUtil = jwtUtil;
        this.internalGatewaySecret = internalGatewaySecret != null ? internalGatewaySecret.trim() : "";
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain)
    {
        ServerHttpRequest sanitizedRequest = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.remove("X-User-Id");
                    headers.remove("X-User-Email");
                    headers.remove("X-User-Phone");
                    headers.remove("X-User-Role");
                    headers.remove(INTERNAL_GATEWAY_SECRET_HEADER);
                }).build();

        ServerWebExchange sanitizedExchange = exchange.mutate().request(sanitizedRequest).build();

        String authHeader = sanitizedExchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);

        if (authHeader == null || !authHeader.startsWith("Bearer "))
        {
            return chain.filter(sanitizedExchange);
        }

        String token = authHeader.substring(7);

        if (jwtUtil.isTokenValid(token))
        {
            String email = jwtUtil.extractEmail(token);
            String phone = jwtUtil.extractPhone(token);
            List<String> roles = jwtUtil.extractRole(token);
            String userId = jwtUtil.extractUserId(token);

            List<String> normalizedRoles = roles.stream()
                    .map(r -> {
                        String upper = r.trim().toUpperCase(Locale.ROOT);
                        return upper.startsWith("ROLE_") ? upper : "ROLE_" + upper;
                    })
                    .toList();

            List<SimpleGrantedAuthority> authorities = normalizedRoles.stream()
                    .map(SimpleGrantedAuthority::new)
                    .toList();

            String principal = email != null && !email.isBlank()
                    ? email
                    : (phone != null && !phone.isBlank() ? phone : userId);

            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(principal, null, authorities);

            // Mutate request headers with verified user details and internal gateway secret
            ServerHttpRequest.Builder requestBuilder = sanitizedExchange.getRequest().mutate()
                    .header("X-User-Id", userId != null ? userId : "")
                    .header("X-User-Email", email != null ? email : "")
                    .header("X-User-Phone", phone != null ? phone : "")
                    .header("X-User-Role", String.join(",", normalizedRoles));

            if (!internalGatewaySecret.isBlank())
            {
                requestBuilder.header(INTERNAL_GATEWAY_SECRET_HEADER, internalGatewaySecret);
            }

            ServerHttpRequest mutatedRequest = requestBuilder.build();
            ServerWebExchange mutatedExchange = sanitizedExchange.mutate().request(mutatedRequest).build();

            return chain.filter(mutatedExchange)
                    .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
        }

        return chain.filter(sanitizedExchange);
    }
}
