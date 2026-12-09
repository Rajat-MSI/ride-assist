package com.example.aiservice.components;

import com.example.aiservice.dto.BikeDto;
import com.example.commonexecptionhandler.exception.BusinessContextException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Slf4j
@Service
public class BikeClientComponent
{
    private static final Pattern SAFE_BIKE_NAME_PATTERN =
            Pattern.compile("^[a-zA-Z0-9\\s\\-_.&/]{1,60}$");

    @Autowired
    @Qualifier("loadBalancedWebClientBuilder")
    private WebClient.Builder webClientBuilder;

    @Value("${app.services.user-service.url:http://user-service}")
    private String userServiceUrl;

    public record BikeResolution(BikeDto bike, boolean userServiceUnavailable)
    {
    }

    public BikeDto resolveActiveBike(String userEmail, String reqBrand, String reqModel)
    {
        return resolveActiveBikeWithStatus(userEmail, reqBrand, reqModel).bike();
    }

    public BikeResolution resolveActiveBikeWithStatus(String userEmail, String reqBrand, String reqModel)
    {
        String normalizedBrand = validateAndNormalizeBikeField(reqBrand, "brand");
        String normalizedModel = validateAndNormalizeBikeField(reqModel, "model");

        if (normalizedBrand != null && normalizedModel != null)
        {
            return new BikeResolution(new BikeDto(normalizedBrand, normalizedModel), false);
        }

        if (userEmail != null && !userEmail.isBlank())
        {
            try
            {
                List<BikeDto> bikes = webClientBuilder.build()
                        .get()
                        .uri(userServiceUrl + "/api/users/bikes")
                        .header("X-User-Email", userEmail.trim().toLowerCase(Locale.ROOT))
                        .retrieve()
                        .bodyToMono(new ParameterizedTypeReference<List<BikeDto>>() {})
                        .timeout(Duration.ofSeconds(2))
                        .block();
                if (bikes != null && !bikes.isEmpty())
                {
                    if (normalizedBrand != null)
                    {
                        BikeDto matched = bikes.stream()
                                .filter(b -> b.getBrand() != null
                                        && b.getBrand().trim().toLowerCase(Locale.ROOT).equals(normalizedBrand))
                                .findFirst()
                                .orElse(bikes.getFirst());
                        return new BikeResolution(matched, false);
                    }
                    return new BikeResolution(bikes.getFirst(), false);
                }
            }
            catch (Exception e)
            {
                log.error("Failed to fetch registered bikes from user-service for [{}]: {}", userEmail, e.getMessage());
                return new BikeResolution(null, true);
            }
        }

        log.info("No active motorcycle context found for user [{}]", userEmail);
        return new BikeResolution(null, false);
    }

    static String validateAndNormalizeBikeField(String value, String fieldName)
    {
        if (value == null || value.isBlank())
        {
            return null;
        }
        String trimmed = value.trim();
        if (!SAFE_BIKE_NAME_PATTERN.matcher(trimmed).matches())
        {
            throw new BusinessContextException(
                    "Invalid motorcycle " + fieldName + " format. Use alphanumeric characters, spaces, hyphens, or slashes (max 60 chars).");
        }
        return trimmed.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
