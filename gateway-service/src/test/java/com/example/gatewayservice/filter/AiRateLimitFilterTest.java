package com.example.gatewayservice.filter;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AiRateLimitFilterTest
{
    @Test
    void returns429WhenUserExceedsAiRateLimitWithinWindow()
    {
        AiRateLimitFilter filter = new AiRateLimitFilter(2, 60);
        AtomicInteger downstreamCalls = new AtomicInteger(0);
        WebFilterChain chain = ex -> {
            downstreamCalls.incrementAndGet();
            return Mono.empty();
        };

        for (int i = 0; i < 2; i++)
        {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.post("/api/ai/chat")
                            .header("X-User-Email", "rider@test.com")
                            .build());
            filter.filter(exchange, chain).block();
        }
        assertEquals(2, downstreamCalls.get());

        MockServerWebExchange blocked = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/ai/chat")
                        .header("X-User-Email", "rider@test.com")
                        .build());
        filter.filter(blocked, chain).block();

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, blocked.getResponse().getStatusCode());
        assertEquals(2, downstreamCalls.get());
    }

    @Test
    void doesNotRateLimitNonAiRoutes()
    {
        AiRateLimitFilter filter = new AiRateLimitFilter(1, 60);
        AtomicInteger downstreamCalls = new AtomicInteger(0);
        WebFilterChain chain = ex -> {
            downstreamCalls.incrementAndGet();
            return Mono.empty();
        };

        for (int i = 0; i < 3; i++)
        {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.get("/api/users/bikes")
                            .header("X-User-Email", "rider@test.com")
                            .build());
            filter.filter(exchange, chain).block();
        }

        assertEquals(3, downstreamCalls.get());
    }
}
