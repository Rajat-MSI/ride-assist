package com.example.userservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class KeycloakAuthService
{
    private final RestClient restClient;

    @Value("${app.keycloak.base-url:http://localhost:7080}")
    private String keycloakBaseUrl;

    @Value("${app.keycloak.realm:rideassist-realm}")
    private String realm;

    @Value("${app.keycloak.client-id:rideassist-client}")
    private String clientId;

    @Value("${app.keycloak.client-secret:}")
    private String clientSecret;

    // Fixed internal credential pattern for Phone+OTP authenticated users
    private static final String INTERNAL_PWD_PREFIX = "RideAssist_OtpAuth_";

    public KeycloakAuthService()
    {
        this.restClient = RestClient.builder().build();
    }

    // Optional constructor for custom RestClient (e.g. testing)
    public KeycloakAuthService(RestClient restClient)
    {
        this.restClient = restClient;
    }

    // Fetches Master/Realm Admin Token using Client Credentials grant
    private String getAdminAccessToken()
    {
        MultiValueMap<String, String> formData = new LinkedMultiValueMap<>();
        formData.add("grant_type", "client_credentials");
        formData.add("client_id", clientId);
        if (clientSecret != null && !clientSecret.isBlank())
        {
            formData.add("client_secret", clientSecret);
        }

        String tokenUrl = String.format("%s/realms/%s/protocol/openid-connect/token", keycloakBaseUrl, realm);
        try
        {
            Map<String, Object> response = restClient.post()
                    .uri(tokenUrl)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(formData)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});

            if (response != null && response.containsKey("access_token"))
            {
                return (String) response.get("access_token");
            }
            throw new BusinessContextException("Failed to obtain admin token from Keycloak");
        }
        catch (Exception e)
        {
            log.error("Error retrieving admin token from Keycloak: {}", e.getMessage());
            throw new BusinessContextException("Keycloak connection failed: " + e.getMessage());
        }
    }

    // Creates user in Keycloak with phone as username, sets internal password, and assigns RIDER role
    public String createUserInKeycloak(String phone)
    {
        String adminToken = getAdminAccessToken();
        String usersUrl = String.format("%s/admin/realms/%s/users", keycloakBaseUrl, realm);

        String internalPassword = INTERNAL_PWD_PREFIX + phone;

        Map<String, Object> userPayload = Map.of(
                "username", phone,
                "enabled", true,
//                "firstName", firstname != null ? firstname : "",
//                "lastName", lastname != null ? lastname : "",
//                "email", email != null ? email : "",
//                "emailVerified", email != null && !email.isBlank(),
                "credentials", List.of(Map.of(
                        "type", "password",
                        "value", internalPassword,
                        "temporary", false
                ))
        );

        try
        {
            var response = restClient.post()
                    .uri(usersUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(userPayload)
                    .retrieve()
                    .toBodilessEntity();

            URI location = response.getHeaders().getLocation();
            String userId;
            if (location != null)
            {
                String path = location.getPath();
                userId = path.substring(path.lastIndexOf('/') + 1);
            }
            else
            {
                // Fallback: lookup by username
                userId = getUserIdByPhone(phone, adminToken);
            }

            log.info("Created user in Keycloak with username/phone [{}] and ID [{}]", phone, userId);

            // Assign RIDER realm role
            assignRoleToUser(userId, "USER", adminToken);

            return userId;
        }
        catch (Exception e)
        {
            log.error("Failed to create user in Keycloak for phone [{}]: {}", phone, e.getMessage());
            throw new BusinessContextException("Failed to create user in Keycloak: " + e.getMessage());
        }
    }

    // Obtains official signed JWT token for the phone number
    public Map<String, Object> obtainTokenForPhone(String phone)
    {
        String tokenUrl = String.format("%s/realms/%s/protocol/openid-connect/token", keycloakBaseUrl, realm);
        String internalPassword = INTERNAL_PWD_PREFIX + phone;

        MultiValueMap<String, String> formData = new LinkedMultiValueMap<>();
        formData.add("grant_type", "password");
        formData.add("client_id", clientId);
        if (clientSecret != null && !clientSecret.isBlank())
        {
            formData.add("client_secret", clientSecret);
        }
        formData.add("username", phone);
        formData.add("password", internalPassword);

        try
        {
            return restClient.post()
                    .uri(tokenUrl)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(formData)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
        }
        catch (Exception e)
        {
            log.error("Failed to obtain JWT token from Keycloak for phone [{}]: {}", phone, e.getMessage());
            throw new BusinessContextException("Failed to authenticate user against Keycloak: " + e.getMessage());
        }
    }

    // Updates phone number (username & internal password) in Keycloak for account recovery
    public void updateUserPhone(String keycloakUserId, String newPhone)
    {
        String adminToken = getAdminAccessToken();
        String userUrl = String.format("%s/admin/realms/%s/users/%s", keycloakBaseUrl, realm, keycloakUserId);

        Map<String, Object> updatePayload = Map.of(
                "username", newPhone
        );

        try
        {
            restClient.put()
                    .uri(userUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(updatePayload)
                    .retrieve()
                    .toBodilessEntity();

            // Reset password to match new phone
            String resetPwdUrl = String.format("%s/admin/realms/%s/users/%s/reset-password", keycloakBaseUrl, realm, keycloakUserId);
            Map<String, Object> pwdPayload = Map.of(
                    "type", "password",
                    "value", INTERNAL_PWD_PREFIX + newPhone,
                    "temporary", false
            );

            restClient.put()
                    .uri(resetPwdUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(pwdPayload)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Successfully updated Keycloak user [{}] with new phone [{}]", keycloakUserId, newPhone);
        }
        catch (Exception e)
        {
            log.error("Failed to update phone for user [{}] in Keycloak: {}", keycloakUserId, e.getMessage());
            throw new BusinessContextException("Failed to update user in Keycloak: " + e.getMessage());
        }
    }

    private String getUserIdByPhone(String phone, String adminToken)
    {
        String searchUrl = String.format("%s/admin/realms/%s/users?username=%s&exact=true", keycloakBaseUrl, realm, phone);
        List<Map<String, Object>> users = restClient.get()
                .uri(searchUrl)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});

        if (users != null && !users.isEmpty())
        {
            return (String) users.getFirst().get("id");
        }
        return null;
    }

    private void assignRoleToUser(String userId, String roleName, String adminToken)
    {
        try
        {
            // Lookup role details
            String roleUrl = String.format("%s/admin/realms/%s/roles/%s", keycloakBaseUrl, realm, roleName);
            Map<String, Object> roleObj = restClient.get()
                    .uri(roleUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});

            if (roleObj != null)
            {
                // Map role to user
                String mappingUrl = String.format("%s/admin/realms/%s/users/%s/role-mappings/realm", keycloakBaseUrl, realm, userId);
                restClient.post()
                        .uri(mappingUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(List.of(roleObj))
                        .retrieve()
                        .toBodilessEntity();

                log.info("Assigned role [{}] to Keycloak user [{}]", roleName, userId);
            }
        }
        catch (Exception e)
        {
            log.warn("Could not assign role [{}] to user [{}]: {}", roleName, userId, e.getMessage());
        }
    }
}
