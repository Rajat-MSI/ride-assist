package com.example.aiservice.components;

import com.example.aiservice.dto.BikeDto;
import com.example.commonexecptionhandler.exception.BusinessContextException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BikeClientComponentTest
{
    @Test
    void resolveActiveBikeNormalizesExplicitBrandAndModelWithoutRemoteCall()
    {
        ExchangeFunction failingExchange = req -> {
            throw new AssertionError("Should not call user-service when brand and model are provided");
        };
        BikeClientComponent component = createComponent(failingExchange);

        BikeDto result = component.resolveActiveBike("rider@test.com", "  Royal Enfield ", " Guerrilla 450 ");

        assertNotNull(result);
        assertEquals("royal enfield", result.getBrand());
        assertEquals("guerrilla 450", result.getModel());
    }

    @Test
    void resolveActiveBikeMatchesRequestedBrandWhenModelIsOmitted()
    {
        String json = """
                [
                  {"brand":"honda","model":"cb350"},
                  {"brand":"royal enfield","model":"himalayan 450"}
                ]
                """;
        ExchangeFunction stubExchange = req -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .body(json)
                .build());
        BikeClientComponent component = createComponent(stubExchange);

        BikeDto result = component.resolveActiveBike("rider@test.com", "Royal Enfield", null);

        assertNotNull(result);
        assertEquals("royal enfield", result.getBrand());
        assertEquals("himalayan 450", result.getModel());
    }

    @Test
    void resolveActiveBikeReturnsNullWhenUserServiceFails()
    {
        ExchangeFunction errorExchange = req -> Mono.error(new RuntimeException("Connection refused"));
        BikeClientComponent component = createComponent(errorExchange);

        BikeDto result = component.resolveActiveBike("rider@test.com", null, null);
        BikeClientComponent.BikeResolution resolution = component.resolveActiveBikeWithStatus("rider@test.com", null, null);

        assertNull(result);
        assertNull(resolution.bike());
        assertTrue(resolution.userServiceUnavailable());
    }

    @Test
    void resolveActiveBikeReturnsNoUnavailableFlagWhenUserHasNoBikes()
    {
        ExchangeFunction emptyExchange = req -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .body("[]")
                .build());
        BikeClientComponent component = createComponent(emptyExchange);

        BikeClientComponent.BikeResolution resolution = component.resolveActiveBikeWithStatus("rider@test.com", null, null);

        assertNull(resolution.bike());
        assertFalse(resolution.userServiceUnavailable());
    }

    @Test
    void resolveActiveBikeRejectsInvalidOrInjectedBrandAndModelFormat()
    {
        BikeClientComponent component = createComponent(req -> Mono.empty());

        assertThrows(BusinessContextException.class,
                () -> component.resolveActiveBike("rider@test.com", "royal'; DROP TABLE--", "guerrilla 450"));
        assertThrows(BusinessContextException.class,
                () -> component.resolveActiveBike("rider@test.com", "royal enfield", "${java.version}"));
    }

    private BikeClientComponent createComponent(ExchangeFunction exchangeFunction)
    {
        BikeClientComponent component = new BikeClientComponent();
        ReflectionTestUtils.setField(component, "webClientBuilder", WebClient.builder().exchangeFunction(exchangeFunction));
        ReflectionTestUtils.setField(component, "userServiceUrl", "http://user-service");
        return component;
    }
}
