package com.example.aiservice.components;

import com.example.aiservice.dto.BikeDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.List;

@Slf4j
@Service
public class BikeClientComponent
{
    @Autowired
    private WebClient.Builder webClientBuilder;

    private static final String USER_SERVICE_URL = "http://user-service";

    public BikeDto resolveActiveBike(String userEmail,String reqBrand, String reqModel)
    {
        if(reqBrand != null && !reqBrand.isBlank() && reqModel != null && !reqModel.isBlank())
        {
            return new BikeDto(reqBrand.trim().toLowerCase(), reqModel.trim().toLowerCase());
        }

        if(userEmail != null && !userEmail.isBlank())
        {
            try
            {
                List<BikeDto> bikes = webClientBuilder.build()
                        .get()
                        .uri(USER_SERVICE_URL + "/api/users/bikes")
                        .header("X-User-Email",userEmail.trim().toLowerCase())
                        .retrieve()
                        .bodyToMono(new ParameterizedTypeReference<List<BikeDto>>() {})
                        .timeout(Duration.ofSeconds(2))
                        .block();
                if(bikes != null && !bikes.isEmpty())
                {
                    // need to implement primary bike, APIs will be developed later on
                    return bikes.getFirst();
                }
            }
            catch (Exception e)
            {
                log.error("Failed to fetch registered bikes from user-service for [{}]: {}", userEmail, e.getMessage());            }
        }
        log.info("No active motorcycle context found for user [{}]", userEmail);
        return null; // triggers clarification prompt
    }

}
