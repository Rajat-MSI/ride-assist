package com.example.userservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.exception.ResourceAlreadyExistsException;
import com.example.commonexecptionhandler.exception.ResourceNotFoundException;
import com.example.commonexecptionhandler.util.CryptoUtil;
import com.example.userservice.config.KafkaTopicConfig;
import com.example.userservice.dto.*;
import com.example.userservice.event.SendOtpEvent;
import com.example.userservice.model.OtpPurpose;
import com.example.userservice.model.User;
import com.example.userservice.model.UserRole;
import com.example.userservice.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.modelmapper.ModelMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Slf4j
@Service
public class UserAuthService
{
    private static final Pattern PHONE_PATTERN = Pattern.compile("^[+]?[0-9]{10,15}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private OtpService otpService;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private ModelMapper modelMapper;

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Value("${app.notification.login-channels:EMAIL}")
    private List<String> loginChannels;
    @Value("${app.notification.recovery-channels:EMAIL}")
    private List<String> recoveryChannels;
    @Value("${app.security.payload-encryption-key}")
    private String payloadEncryptionKey;

    public MessageResponse sendOtp(EmailOtpRequest otpRequest)
    {
        String rawEmail = otpRequest != null ? otpRequest.getEmail() : null;
        if (rawEmail == null || rawEmail.trim().isEmpty())
        {
            throw new BusinessContextException("email is required");
        }
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL_PATTERN.matcher(email).matches())
        {
            throw new BusinessContextException("invalid email format");
        }

        // generate and store salted hash of otp in redis for 5m under LOGIN namespace
        String otp = otpService.generateOtp(email, OtpPurpose.LOGIN);

        Optional<User> user = userRepository.findByEmail(email);
        String linkedEmail = (user.isPresent()) ? user.get().getEmail() : email;

        String encryptedOtp = CryptoUtil.encrypt(otp, payloadEncryptionKey);

        SendOtpEvent event = SendOtpEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .recipient(email)
                .emailRecipient(linkedEmail)
                .otp(encryptedOtp)
                .channel(loginChannels)
                .ttlMinutes(5)
                .timestamp(Instant.now())
                .build();
        publishOtpEvent(email, event, "login", OtpPurpose.LOGIN);
        log.info("Published login OTP event to Kafka for [{}] on channels {}", email, loginChannels);

        return new MessageResponse("OTP sent successfully to " + email, true);
    }

    public AuthResponse verifyOtp(VerifyOtpRequest otpRequest)
    {
        String rawEmail = otpRequest != null ? otpRequest.getEmail() : null;
        String rawOtp = otpRequest != null ? otpRequest.getOtp() : null;

        if (rawEmail == null || rawEmail.trim().isEmpty() || rawOtp == null || rawOtp.trim().isEmpty())
        {
            throw new BusinessContextException("invalid or expired OTP");
        }

        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        String otp = rawOtp.trim();

        boolean isValid = otpService.validateOtp(email, otp, OtpPurpose.LOGIN);
        if (!isValid)
        {
            throw new BusinessContextException("invalid or expired OTP");
        }
        Optional<User> existingUser = userRepository.findByEmail(email);
        boolean isNewUser = existingUser.isEmpty();
        User user;

        if (isNewUser)
        {
            log.warn("{} not found in the system, registering new user", email);
            Set<UserRole> roles;
            if (email.equals("uic.19bca1162@gmail.com"))
            {
                roles = Set.of(UserRole.USER, UserRole.ADMIN);
            }
            else
            {
                roles = Set.of(UserRole.USER);
            }

            User newUser = User.builder()
                    .email(email)
                    .role(roles)
                    .build();

            user = userRepository.save(newUser);
        }
        else
        {
            user = existingUser.get();
        }

        String accessToken = jwtService.generateAccessToken(user);
        String refreshToken = jwtService.generateRefreshToken(user);

        var userResponse = modelMapper.map(user, UserResponse.class);

        return AuthResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .expiresIn(jwtService.getAccessTokenExpirationSeconds())
                .refreshExpiresIn(jwtService.getRefreshTokenExpirationSeconds())
                .tokenType("Bearer")
                .isNewUser(isNewUser)
                .user(userResponse)
                .build();
    }

    public AuthResponse refreshToken(RefreshTokenRequest refreshRequest)
    {
        String rawToken = refreshRequest != null ? refreshRequest.getRefreshToken() : null;
        if (rawToken == null || rawToken.isBlank())
        {
            throw new BusinessContextException("refresh token is required");
        }

        String token = rawToken.trim();
        if (!jwtService.isRefreshTokenValid(token))
        {
            throw new BusinessContextException("invalid or expired refresh token");
        }

        String userId = jwtService.extractUserId(token);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("user", "id", userId));

        String accessToken = jwtService.generateAccessToken(user);
        String newRefreshToken = jwtService.generateRefreshToken(user);
        var userResponse = modelMapper.map(user, UserResponse.class);

        return AuthResponse.builder()
                .accessToken(accessToken)
                .refreshToken(newRefreshToken)
                .expiresIn(jwtService.getAccessTokenExpirationSeconds())
                .refreshExpiresIn(jwtService.getRefreshTokenExpirationSeconds())
                .tokenType("Bearer")
                .isNewUser(false)
                .user(userResponse)
                .build();
    }

    public MessageResponse sendRecoveryOtp(EmailOtpRequest otpRequest)
    {
        String rawEmail = otpRequest != null ? otpRequest.getEmail() : null;
        if (rawEmail == null || rawEmail.trim().isEmpty())
        {
            throw new BusinessContextException("email is required");
        }
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL_PATTERN.matcher(email).matches())
        {
            throw new BusinessContextException("invalid email format");
        }

        userRepository.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("user", "email", email));
        // generate and store salted hash otp in Redis under RECOVERY namespace
        String otp = otpService.generateOtp(email, OtpPurpose.RECOVERY);
        String encryptedOtp = CryptoUtil.encrypt(otp, payloadEncryptionKey);

        SendOtpEvent event = SendOtpEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .recipient(email)
                .emailRecipient(email)
                .otp(encryptedOtp)
                .channel(recoveryChannels)
                .ttlMinutes(5)
                .timestamp(Instant.now())
                .build();

        publishOtpEvent(email, event, "recovery", OtpPurpose.RECOVERY);
        log.info("Published recovery OTP event to Kafka for [{}] on channels {}", email, recoveryChannels);
        return new MessageResponse("recovery OTP sent successfully to " + email, true);
    }

    public void recoverAccount(RecoverAccountRequest accountRequest)
    {
        String rawEmail = accountRequest != null ? accountRequest.getEmail() : null;
        String rawOtp = accountRequest != null ? accountRequest.getOtp() : null;
        String rawNewPhone = accountRequest != null ? accountRequest.getNewPhone() : null;

        if (rawEmail == null || rawEmail.trim().isEmpty() || rawOtp == null || rawOtp.trim().isEmpty())
        {
            throw new BusinessContextException("invalid or expired OTP");
        }

        if (rawNewPhone == null || rawNewPhone.trim().isEmpty())
        {
            throw new BusinessContextException("newPhone is required");
        }
        String newPhone = rawNewPhone.trim();
        if (!PHONE_PATTERN.matcher(newPhone).matches())
        {
            throw new BusinessContextException("invalid phone number format");
        }

        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        String otp = rawOtp.trim();

        // Check user existence and phone uniqueness BEFORE consuming OTP in Redis
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("user", "email", email));

        if (!newPhone.equals(user.getPhone()) && userRepository.existsByPhone(newPhone))
        {
            throw new ResourceAlreadyExistsException("phone number " + newPhone + " is already in use");
        }

        boolean isValid = otpService.validateOtp(email, otp, OtpPurpose.RECOVERY);
        if (!isValid)
        {
            throw new BusinessContextException("invalid or expired OTP");
        }

        user.setPhone(newPhone);
        try
        {
            user = userRepository.save(user);
        }
        catch (DuplicateKeyException ex)
        {
            throw new ResourceAlreadyExistsException("phone number " + newPhone + " is already in use");
        }
        log.info("Account recovered for user [{}]. Phone updated to [{}]", user.getId(), newPhone);
    }

    private void publishOtpEvent(String email, SendOtpEvent event, String flow, OtpPurpose purpose)
    {
        try
        {
            var future = kafkaTemplate.send(KafkaTopicConfig.NOTIFICATION_OTP_TOPIC, email, event);
            if (future != null)
            {
                future.get(5, TimeUnit.SECONDS);
            }
        }
        catch (InterruptedException ex)
        {
            Thread.currentThread().interrupt();
            otpService.rollbackOtp(email, purpose);
            log.error("Interrupted while publishing {} OTP event to Kafka for [{}]", flow, email, ex);
            throw new BusinessContextException("failed to send OTP notification, please try again");
        }
        catch (Exception ex)
        {
            otpService.rollbackOtp(email, purpose);
            log.error("Failed to publish {} OTP event to Kafka for [{}]: {}", flow, email, ex.getMessage(), ex);
            throw new BusinessContextException("failed to send OTP notification, please try again");
        }
    }
}
