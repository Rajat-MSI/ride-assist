package com.example.gatewayservice.filter;

import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reactive per-user sliding/fixed-window rate limiter protecting /api/ai/** routes from bursts.
 */
public class AiRateLimitFilter implements WebFilter
{
    private static final String AI_PATH_PREFIX = "/api/ai/";
    private static final String TOO_MANY_REQUESTS_BODY =
            "{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"AI request rate limit exceeded. Please retry shortly.\"}";

    private final int maxRequests;
    private final long windowMillis;
    private final Clock clock;
    private final Map<String, WindowCounter> counters = new ConcurrentHashMap<>();

    public AiRateLimitFilter(int maxRequests, long windowSeconds)
    {
        this(maxRequests, windowSeconds, Clock.systemUTC());
    }

    AiRateLimitFilter(int maxRequests, long windowSeconds, Clock clock)
    {
        this.maxRequests = Math.max(1, maxRequests);
        this.windowMillis = Math.max(1, windowSeconds) * 1000L;
        this.clock = clock;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain)
    {
        ServerHttpRequest request = exchange.getRequest();
        if (HttpMethod.OPTIONS.equals(request.getMethod()))
        {
            return chain.filter(exchange);
        }

        String path = request.getURI().getPath();
        if (path == null || !path.startsWith(AI_PATH_PREFIX))
        {
            return chain.filter(exchange);
        }

        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .map(auth -> auth != null && auth.getName() != null && !auth.getName().isBlank()
                        ? auth.getName()
                        : resolveClientKey(request))
                .defaultIfEmpty(resolveClientKey(request))
                .flatMap(rateKey -> {
                    if (!allowRequest(rateKey))
                    {
                        return writeTooManyRequests(exchange.getResponse());
                    }
                    return chain.filter(exchange);
                });
    }

    boolean allowRequest(String rateKey)
    {
        long now = clock.millis();
        long currentWindow = now / windowMillis;

        if (counters.size() > 5000)
        {
            counters.entrySet().removeIf(entry -> entry.getValue().windowId() < currentWindow - 1);
        }

        WindowCounter updated = counters.compute(rateKey, (k, existing) -> {
            if (existing == null || existing.windowId() != currentWindow)
            {
                return new WindowCounter(currentWindow, 1);
            }
            return new WindowCounter(currentWindow, existing.count() + 1);
        });

        return updated.count() <= maxRequests;
    }

    private String resolveClientKey(ServerHttpRequest request)
    {
        String userId = request.getHeaders().getFirst("X-User-Id");
        if (userId != null && !userId.isBlank())
        {
            return "uid:" + userId.trim();
        }
        String userEmail = request.getHeaders().getFirst("X-User-Email");
        if (userEmail != null && !userEmail.isBlank())
        {
            return "email:" + userEmail.trim().toLowerCase();
        }
        String userPhone = request.getHeaders().getFirst("X-User-Phone");
        if (userPhone != null && !userPhone.isBlank())
        {
            return "phone:" + userPhone.trim();
        }
        if (request.getRemoteAddress() != null && request.getRemoteAddress().getAddress() != null)
        {
            return "ip:" + request.getRemoteAddress().getAddress().getHostAddress();
        }
        return "ip:unknown";
    }

    private Mono<Void> writeTooManyRequests(ServerHttpResponse response)
    {
        response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().set("Retry-After", String.valueOf(Math.max(1L, windowMillis / 1000L)));
        DataBuffer buffer = response.bufferFactory().wrap(TOO_MANY_REQUESTS_BODY.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    private record WindowCounter(long windowId, int count)
    {
    }
}
