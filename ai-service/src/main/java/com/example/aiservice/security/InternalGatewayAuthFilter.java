package com.example.aiservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Enforces that every /api/ai/** request originates from the trusted API Gateway
 * with verified identity and RBAC headers (preventing direct :8083 bypass and header spoofing).
 */
@Slf4j
@Component
public class InternalGatewayAuthFilter extends OncePerRequestFilter
{
    public static final String INTERNAL_GATEWAY_SECRET_HEADER = "X-Internal-Gateway-Secret";

    private final String internalGatewaySecret;
    private final boolean enforceInternalGateway;

    public InternalGatewayAuthFilter(
            @Value("${app.security.internal-gateway-secret:}") String internalGatewaySecret,
            @Value("${app.security.enforce-internal-gateway:true}") boolean enforceInternalGateway)
    {
        this.internalGatewaySecret = internalGatewaySecret != null ? internalGatewaySecret.trim() : "";
        this.enforceInternalGateway = enforceInternalGateway;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException
    {
        if (!enforceInternalGateway || HttpMethod.OPTIONS.matches(request.getMethod()))
        {
            filterChain.doFilter(request, response);
            return;
        }

        String path = request.getRequestURI();
        if (path == null || !path.startsWith("/api/ai"))
        {
            filterChain.doFilter(request, response);
            return;
        }

        String providedSecret = request.getHeader(INTERNAL_GATEWAY_SECRET_HEADER);
        if (!StringUtils.hasText(internalGatewaySecret) || !constantTimeEquals(internalGatewaySecret, providedSecret))
        {
            log.warn("Blocked direct/untrusted request to [{}] from remote [{}]", path, request.getRemoteAddr());
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized",
                    "Requests must be authenticated via the API Gateway.");
            return;
        }

        Set<String> roles = parseRoles(request.getHeader("X-User-Role"));

        if (path.startsWith("/api/ai/doc"))
        {
            if (!roles.contains("ROLE_ADMIN"))
            {
                log.warn("Forbidden admin document access attempt on [{}] with roles {}", path, roles);
                writeError(response, HttpServletResponse.SC_FORBIDDEN, "Forbidden",
                        "Admin role is required to access AI document management endpoints.");
                return;
            }
            filterChain.doFilter(request, response);
            return;
        }

        if (path.startsWith("/api/ai/chat"))
        {
            boolean hasIdentity = StringUtils.hasText(request.getHeader("X-User-Email"))
                    || StringUtils.hasText(request.getHeader("X-User-Id"))
                    || StringUtils.hasText(request.getHeader("X-User-Phone"));
            if (!hasIdentity)
            {
                log.warn("Missing verified user identity headers on [{}]", path);
                writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized",
                        "Authenticated user identity is required.");
                return;
            }
            if (!roles.contains("ROLE_USER") && !roles.contains("ROLE_ADMIN"))
            {
                log.warn("Forbidden chat access attempt on [{}] with roles {}", path, roles);
                writeError(response, HttpServletResponse.SC_FORBIDDEN, "Forbidden",
                        "USER or ADMIN role is required to access AI chat endpoints.");
                return;
            }
            filterChain.doFilter(request, response);
            return;
        }

        if (!roles.contains("ROLE_ADMIN"))
        {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "Forbidden",
                    "Admin role is required.");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private Set<String> parseRoles(String roleHeader)
    {
        if (!StringUtils.hasText(roleHeader))
        {
            return Set.of();
        }
        return Arrays.stream(roleHeader.split(","))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .map(r -> r.toUpperCase(Locale.ROOT))
                .map(r -> r.startsWith("ROLE_") ? r : "ROLE_" + r)
                .collect(Collectors.toSet());
    }

    private boolean constantTimeEquals(String expected, String provided)
    {
        if (!StringUtils.hasText(provided))
        {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.trim().getBytes(StandardCharsets.UTF_8));
    }

    private void writeError(HttpServletResponse response, int status, String error, String message) throws IOException
    {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String body = String.format("{\"status\":%d,\"error\":\"%s\",\"message\":\"%s\"}",
                status, error, message.replace("\"", "\\\""));
        response.getWriter().write(body);
    }
}
