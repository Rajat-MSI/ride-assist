package com.example.userservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.exception.ResourceAlreadyExistsException;
import com.example.commonexecptionhandler.exception.ResourceNotFoundException;
import com.example.userservice.dto.*;
import com.example.userservice.model.User;
import com.example.userservice.model.UserRole;
import com.example.userservice.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.modelmapper.ModelMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;

@Slf4j
@Service
public class UserAuthService
{
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private OtpService otpService;
    @Autowired
    private KeycloakAuthService keycloakAuthService;
    @Autowired
    private ModelMapper modelMapper;

    public MessageResponse sendPhoneOtp(PhoneOtpRequest otpRequest)
    {
        String phone = otpRequest.getPhone();
        if(phone == null || phone.isEmpty())
        {
            throw new BusinessContextException("phone number is required");
        }
        otpService.generateOtp(phone);
        return new MessageResponse("OTP sent successfully to " + phone,true);
    }

    public AuthResponse verifyOtp(VerifyOtpRequest otpRequest)
    {
        String phone = otpRequest.getPhone();
        String otp = otpRequest.getOtp();

        boolean isValid = otpService.validateOtp(phone,otp);
        if(!isValid)
        {
            throw new BusinessContextException("invalid or expired OTP");
        }
        User user = userRepository.findByPhone(phone);
        boolean isNewUser = false;

        if(user == null)
        {
            isNewUser = true;
            log.warn("{} not found in the system, registering new user", phone);
            String keyCloakId = keycloakAuthService.createUserInKeycloak(phone);
            user = User.builder()
                    .phone(phone)
                    .keyCloakId(keyCloakId)
                    .role(UserRole.USER)
                    .build();
            user = userRepository.save(user);
        }
            Map<String, Object> tokenResponse = keycloakAuthService.obtainTokenForPhone(phone);

            var userResponse = modelMapper.map(user, UserResponse.class);

            return AuthResponse.builder()
                    .accessToken((String) tokenResponse.get("access_token"))
                    .refreshToken((String) tokenResponse.get("refresh_token"))
                    .expiresIn((Integer) tokenResponse.get("expires_in"))
                    .refreshExpiresIn((Integer) tokenResponse.get("refresh_expires_in"))
                    .tokenType((String) tokenResponse.getOrDefault("token_type", "Bearer"))
                    .isNewUser(isNewUser)
                    .user(userResponse)
                    .build();
    }

    public MessageResponse sendRecoveryOtp(EmailOtpRequest otpRequest)
    {
        String email = otpRequest.getEmail();
        if(email == null || email.isEmpty())
        {
            throw new BusinessContextException("email is required");
        }

        userRepository.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("user","email",email));
        otpService.generateOtp(email);
        return new MessageResponse("recovery OTP sent successfully to " + email,true);
    }

    public AuthResponse recoverAccount(RecoverAccountRequest accountRequest)
    {
        String email = accountRequest.getEmail();
        String otp = accountRequest.getOtp();
        String newPhone = accountRequest.getNewPhone();

        boolean isValid = otpService.validateOtp(email,otp);
        if (!isValid)
        {
            throw new BusinessContextException("invalid or expired OTP");
        }

        if (userRepository.existsByPhone(newPhone))
        {
            throw new ResourceAlreadyExistsException("phone number "+newPhone+ " is already in use");
        }

        User user = userRepository.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("user","email",email));
        keycloakAuthService.updateUserPhone(user.getKeyCloakId(),newPhone);
        user.setPhone(newPhone);
        user = userRepository.save(user);
        log.info("Account recovered for user [{}]. Phone updated to [{}]", user.getId(), newPhone);

        Map<String, Object> tokenResponse = keycloakAuthService.obtainTokenForPhone(newPhone);
        UserResponse userResponse = modelMapper.map(user, UserResponse.class);

        return AuthResponse.builder()
                .accessToken((String) tokenResponse.get("access_token"))
                .refreshToken((String) tokenResponse.get("refresh_token"))
                .expiresIn((Integer) tokenResponse.get("expires_in"))
                .refreshExpiresIn((Integer) tokenResponse.get("refresh_expires_in"))
                .tokenType((String) tokenResponse.getOrDefault("token_type", "Bearer"))
                .isNewUser(false)
                .user(userResponse)
                .build();
    }
}
