package com.example.aiservice.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class InternalGatewayAuthFilterTest
{
    private static final String SECRET = "RideAssistInternalGatewaySecret2026!";

    @Test
    void blocksDirectAccessMissingOrInvalidGatewaySecret() throws Exception
    {
        InternalGatewayAuthFilter filter = new InternalGatewayAuthFilter(SECRET, true);
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest missingSecretReq = new MockHttpServletRequest("POST", "/api/ai/chat");
        missingSecretReq.addHeader("X-User-Email", "spoof@evil.com");
        missingSecretReq.addHeader("X-User-Role", "ROLE_ADMIN");
        MockHttpServletResponse missingSecretResp = new MockHttpServletResponse();

        filter.doFilter(missingSecretReq, missingSecretResp, chain);

        assertEquals(401, missingSecretResp.getStatus());
        verify(chain, never()).doFilter(missingSecretReq, missingSecretResp);

        MockHttpServletRequest wrongSecretReq = new MockHttpServletRequest("POST", "/api/ai/chat");
        wrongSecretReq.addHeader(InternalGatewayAuthFilter.INTERNAL_GATEWAY_SECRET_HEADER, "wrong");
        wrongSecretReq.addHeader("X-User-Email", "rider@test.com");
        wrongSecretReq.addHeader("X-User-Role", "ROLE_USER");
        MockHttpServletResponse wrongSecretResp = new MockHttpServletResponse();

        filter.doFilter(wrongSecretReq, wrongSecretResp, chain);

        assertEquals(401, wrongSecretResp.getStatus());
        verify(chain, never()).doFilter(wrongSecretReq, wrongSecretResp);
    }

    @Test
    void enforcesAdminRoleOnDocEndpointsAndAllowsUserOnChatEndpoints() throws Exception
    {
        InternalGatewayAuthFilter filter = new InternalGatewayAuthFilter(SECRET, true);
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest userDocReq = new MockHttpServletRequest("GET", "/api/ai/doc");
        userDocReq.addHeader(InternalGatewayAuthFilter.INTERNAL_GATEWAY_SECRET_HEADER, SECRET);
        userDocReq.addHeader("X-User-Email", "rider@test.com");
        userDocReq.addHeader("X-User-Role", "ROLE_USER");
        MockHttpServletResponse userDocResp = new MockHttpServletResponse();

        filter.doFilter(userDocReq, userDocResp, chain);
        assertEquals(403, userDocResp.getStatus());
        verify(chain, never()).doFilter(userDocReq, userDocResp);

        MockHttpServletRequest adminDocReq = new MockHttpServletRequest("GET", "/api/ai/doc");
        adminDocReq.addHeader(InternalGatewayAuthFilter.INTERNAL_GATEWAY_SECRET_HEADER, SECRET);
        adminDocReq.addHeader("X-User-Email", "admin@test.com");
        adminDocReq.addHeader("X-User-Role", "ROLE_ADMIN");
        MockHttpServletResponse adminDocResp = new MockHttpServletResponse();

        filter.doFilter(adminDocReq, adminDocResp, chain);
        assertEquals(200, adminDocResp.getStatus());
        verify(chain).doFilter(adminDocReq, adminDocResp);

        MockHttpServletRequest phoneUserChatReq = new MockHttpServletRequest("POST", "/api/ai/chat");
        phoneUserChatReq.addHeader(InternalGatewayAuthFilter.INTERNAL_GATEWAY_SECRET_HEADER, SECRET);
        phoneUserChatReq.addHeader("X-User-Id", "uid-101");
        phoneUserChatReq.addHeader("X-User-Role", "ROLE_USER");
        MockHttpServletResponse phoneUserChatResp = new MockHttpServletResponse();

        filter.doFilter(phoneUserChatReq, phoneUserChatResp, chain);
        assertEquals(200, phoneUserChatResp.getStatus());
        verify(chain).doFilter(phoneUserChatReq, phoneUserChatResp);
    }
}
