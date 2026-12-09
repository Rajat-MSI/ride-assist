package com.example.userservice.controller;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.util.CryptoUtil;
import com.example.userservice.dto.*;
import com.example.userservice.event.SendOtpEvent;
import com.example.userservice.model.Bike;
import com.example.userservice.model.OtpPurpose;
import com.example.userservice.model.User;
import com.example.userservice.model.UserRole;
import com.example.userservice.repository.BikeRepository;
import com.example.userservice.repository.UserRepository;
import com.example.userservice.service.BikeService;
import com.example.userservice.service.JwtService;
import com.example.userservice.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
public class UserAuthLoginIntegrationTest {

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private BikeRepository bikeRepository;

    @Autowired
    private BikeService bikeService;

    @Autowired
    private UserService userService;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Value("${app.security.payload-encryption-key}")
    private String payloadEncryptionKey;

    private static final String TEST_EMAIL = "test.rider@gmail.com";
    private static final String ADMIN_EMAIL = "uic.19bca1162@gmail.com";
    private static final String RECOVER_EMAIL = "recover.user@gmail.com";

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @AfterEach
    void cleanUp() {
        cleanRedisKeys(TEST_EMAIL);
        cleanRedisKeys(ADMIN_EMAIL);
        cleanRedisKeys(RECOVER_EMAIL);
        cleanRedisKeys("quota.user@gmail.com");
        cleanRedisKeys("sec.test@gmail.com");
        cleanRedisKeys("existing.rider@gmail.com");
        cleanRedisKeys("new.rider@gmail.com");
        cleanRedisKeys("mixedcase.rider@gmail.com");
        cleanRedisKeys("kafka.fail@gmail.com");

        bikeRepository.deleteAll();
        userRepository.findByEmail(TEST_EMAIL).ifPresent(userRepository::delete);
        userRepository.findByEmail(ADMIN_EMAIL).ifPresent(userRepository::delete);
        userRepository.findByEmail(RECOVER_EMAIL).ifPresent(userRepository::delete);
        userRepository.findByEmail("existing.rider@gmail.com").ifPresent(userRepository::delete);
        userRepository.findByEmail("new.rider@gmail.com").ifPresent(userRepository::delete);
        userRepository.findByEmail("mixedcase.rider@gmail.com").ifPresent(userRepository::delete);
        userRepository.findByEmail("kafka.fail@gmail.com").ifPresent(userRepository::delete);
        userRepository.findByEmail("other.user@gmail.com").ifPresent(userRepository::delete);

        User u1 = userRepository.findByPhone("9876543210");
        if (u1 != null) userRepository.delete(u1);
        User u2 = userRepository.findByPhone("9999988888");
        if (u2 != null) userRepository.delete(u2);
    }

    private void cleanRedisKeys(String email) {
        String trimmed = email.trim().toLowerCase(Locale.ROOT);
        for (OtpPurpose purpose : OtpPurpose.values()) {
            String prefix = purpose.getKeyPrefix();
            redisTemplate.delete("otp:cooldown:" + prefix + ":" + trimmed);
            redisTemplate.delete("otp:daily:" + prefix + ":" + trimmed);
            redisTemplate.delete("otp:hash:" + prefix + ":" + trimmed);
            redisTemplate.delete("otp:attempts:" + prefix + ":" + trimmed);
        }
    }

    @Test
    @DisplayName("TC_AUTH_001: Send OTP with valid registered user email")
    void testTC_AUTH_001_SendOtp_RegisteredUser() throws Exception {
        userRepository.save(User.builder().email(TEST_EMAIL).role(Set.of(UserRole.USER)).build());

        EmailOtpRequest request = new EmailOtpRequest(TEST_EMAIL);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("OTP sent successfully to " + TEST_EMAIL));

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:login:" + TEST_EMAIL)));
        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:cooldown:login:" + TEST_EMAIL)));
        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(TEST_EMAIL), any(SendOtpEvent.class));
    }

    @Test
    @DisplayName("TC_AUTH_002: Send OTP with valid non-registered (new) user email")
    void testTC_AUTH_002_SendOtp_NewUser() throws Exception {
        EmailOtpRequest request = new EmailOtpRequest(TEST_EMAIL);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:login:" + TEST_EMAIL)));
        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(TEST_EMAIL), any(SendOtpEvent.class));
    }

    @Test
    @DisplayName("TC_AUTH_003: Send OTP with email containing leading/trailing whitespace")
    void testTC_AUTH_003_SendOtp_TrimWhitespace() throws Exception {
        EmailOtpRequest request = new EmailOtpRequest("  " + TEST_EMAIL + "  ");

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:login:" + TEST_EMAIL)));
    }

    @Test
    @DisplayName("TC_AUTH_004: Send OTP with null email")
    void testTC_AUTH_004_SendOtp_NullEmail() throws Exception {
        EmailOtpRequest request = new EmailOtpRequest(null);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("email is required"));

        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    @DisplayName("TC_AUTH_005: Send OTP with empty email string")
    void testTC_AUTH_005_SendOtp_EmptyEmail() throws Exception {
        EmailOtpRequest request = new EmailOtpRequest("");

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("email is required"));

        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    @DisplayName("TC_AUTH_006: Send OTP during active cooldown period (Anti-Flood)")
    void testTC_AUTH_006_SendOtp_ActiveCooldown() throws Exception {
        EmailOtpRequest request = new EmailOtpRequest(TEST_EMAIL);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("TC_AUTH_007: Exceed daily OTP quota (> 10 OTPs in 24 hours)")
    void testTC_AUTH_007_SendOtp_ExceedDailyQuota() throws Exception {
        String email = "quota.user@gmail.com";
        redisTemplate.opsForValue().set("otp:daily:login:" + email, "10");

        EmailOtpRequest request = new EmailOtpRequest(email);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("daily OTP quota exceeded, try again tomorrow"));

        // Rejected request must not hold a leftover cooldown lock
        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:cooldown:login:" + email)));
    }

    @Test
    @DisplayName("TC_AUTH_008: Verify Kafka event payload encryption (AES-256-GCM)")
    void testTC_AUTH_008_SendOtp_VerifyKafkaEncryption() throws Exception {
        String email = "sec.test@gmail.com";
        EmailOtpRequest request = new EmailOtpRequest(email);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());

        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);
        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(email), captor.capture());

        SendOtpEvent sentEvent = captor.getValue();
        assertNotNull(sentEvent.getOtp());
        assertFalse(sentEvent.getOtp().matches("^\\d{6}$"), "OTP in Kafka must NOT be plain 6 digits");

        String decryptedOtp = CryptoUtil.decrypt(sentEvent.getOtp(), payloadEncryptionKey);
        assertTrue(decryptedOtp.matches("^\\d{6}$"), "Decrypted OTP must be valid 6-digit number");
    }

    @Test
    @DisplayName("TC_AUTH_010: Verify valid OTP for new user (Auto-Registration)")
    void testTC_AUTH_010_VerifyOtp_NewUserAutoRegister() throws Exception {
        String email = "new.rider@gmail.com";
        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(email))))
                .andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(email), captor.capture());
        String plainOtp = CryptoUtil.decrypt(captor.getValue().getOtp(), payloadEncryptionKey);

        VerifyOtpRequest verifyRequest = new VerifyOtpRequest(email, plainOtp);
        MvcResult result = mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(verifyRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isNewUser").value(true))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value(email))
                .andReturn();

        AuthResponse authResponse = objectMapper.readValue(result.getResponse().getContentAsString(), AuthResponse.class);
        assertTrue(authResponse.isNewUser());
        assertTrue(jwtService.isTokenValid(authResponse.getAccessToken()));
        Optional<User> createdUser = userRepository.findByEmail(email);
        assertTrue(createdUser.isPresent());
        assertTrue(createdUser.get().getRole().contains(UserRole.USER));
        assertNotNull(createdUser.get().getCreatedAt());
        assertNotNull(createdUser.get().getUpdatedAt());
    }

    @Test
    @DisplayName("TC_AUTH_011: Verify valid OTP for designated Admin email")
    void testTC_AUTH_011_VerifyOtp_AdminAssignment() throws Exception {
        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(ADMIN_EMAIL))))
                .andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(ADMIN_EMAIL), captor.capture());
        String plainOtp = CryptoUtil.decrypt(captor.getValue().getOtp(), payloadEncryptionKey);

        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(ADMIN_EMAIL, plainOtp))))
                .andExpect(status().isOk());

        Optional<User> adminUser = userRepository.findByEmail(ADMIN_EMAIL);
        assertTrue(adminUser.isPresent());
        assertTrue(adminUser.get().getRole().contains(UserRole.ADMIN));
        assertTrue(adminUser.get().getRole().contains(UserRole.USER));
    }

    @Test
    @DisplayName("TC_AUTH_012: Verify valid OTP for existing user (Login)")
    void testTC_AUTH_012_VerifyOtp_ExistingUser() throws Exception {
        String email = "existing.rider@gmail.com";
        userRepository.save(User.builder().email(email).firstname("John").role(Set.of(UserRole.USER)).build());

        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);
        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(email))))
                .andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(email), captor.capture());
        String plainOtp = CryptoUtil.decrypt(captor.getValue().getOtp(), payloadEncryptionKey);

        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(email, plainOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isNewUser").value(false))
                .andExpect(jsonPath("$.user.firstName").value("John"));
    }

    @Test
    @DisplayName("TC_AUTH_013: Verify OTP with wrong/invalid 6-digit code (Attempt 1 of 3)")
    void testTC_AUTH_013_VerifyOtp_WrongCodeAttempt1() throws Exception {
        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(TEST_EMAIL))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, "000000"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));

        assertEquals("1", redisTemplate.opsForValue().get("otp:attempts:login:" + TEST_EMAIL));
        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:login:" + TEST_EMAIL)));
    }

    @Test
    @DisplayName("TC_AUTH_015: Exceed max failed OTP attempts (Attempts > 3) triggers lockout")
    void testTC_AUTH_015_VerifyOtp_MaxAttemptsLockout() throws Exception {
        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(TEST_EMAIL))))
                .andExpect(status().isOk());

        // 3 failed attempts
        for (int i = 1; i <= 3; i++) {
            mockMvc.perform(post("/api/users/auth/verify-otp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, "00000" + i))));
        }

        // 4th attempt triggers lockout
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, "999999"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("too many incorrect attempts, please request a new OTP"));

        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:login:" + TEST_EMAIL)));
        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:attempts:login:" + TEST_EMAIL)));
    }

    @Test
    @DisplayName("TC_AUTH_016: Verify OTP after expiration (key missing in Redis)")
    void testTC_AUTH_016_VerifyOtp_Expired() throws Exception {
        cleanRedisKeys(TEST_EMAIL);

        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, "123456"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));
    }

    @Test
    @DisplayName("TC_AUTH_017: Verify OTP with null email or null OTP")
    void testTC_AUTH_017_VerifyOtp_NullFields() throws Exception {
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(null, null))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));
    }

    @Test
    @DisplayName("TC_AUTH_018: Verify OTP with empty string OTP")
    void testTC_AUTH_018_VerifyOtp_EmptyOtp() throws Exception {
        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(TEST_EMAIL))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, ""))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));

        // Blank OTP must not consume a failed attempt
        assertNull(redisTemplate.opsForValue().get("otp:attempts:login:" + TEST_EMAIL));
    }

    @Test
    @DisplayName("TC_AUTH_019: Replay attack: Verify same OTP a second time after successful login")
    void testTC_AUTH_019_VerifyOtp_ReplayAttack() throws Exception {
        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(TEST_EMAIL))))
                .andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(TEST_EMAIL), captor.capture());
        String plainOtp = CryptoUtil.decrypt(captor.getValue().getOtp(), payloadEncryptionKey);

        // First attempt succeeds
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, plainOtp))))
                .andExpect(status().isOk());

        // Replay attempt must fail
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, plainOtp))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));
    }

    @Test
    @DisplayName("TC_AUTH_020: JWT Token Integrity and Claims Verification")
    void testTC_AUTH_020_VerifyJwtClaims() throws Exception {
        User user = userRepository.save(User.builder().email(TEST_EMAIL).role(Set.of(UserRole.USER)).build());
        String token = jwtService.generateAccessToken(user);

        assertTrue(jwtService.isTokenValid(token));
        assertEquals(TEST_EMAIL, jwtService.extractEmail(token));
        assertEquals(user.getId(), jwtService.extractUserId(token));
    }

    @Test
    @DisplayName("TC_AUTH_021: Case-insensitivity: Send OTP with uppercase/mixed case, verify with lowercase")
    void testTC_AUTH_021_CaseInsensitivity() throws Exception {
        String mixedEmail = "MixedCase.Rider@Gmail.com";
        String lowerEmail = "mixedcase.rider@gmail.com";

        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(mixedEmail))))
                .andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(lowerEmail), captor.capture());
        String plainOtp = CryptoUtil.decrypt(captor.getValue().getOtp(), payloadEncryptionKey);

        // Verify with lowercase email
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(lowerEmail, plainOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(lowerEmail));
    }

    @Test
    @DisplayName("TC_AUTH_022: Send Recovery OTP with valid registered user email")
    void testTC_AUTH_022_SendRecoveryOtp_RegisteredUser() throws Exception {
        userRepository.save(User.builder().email(RECOVER_EMAIL).role(Set.of(UserRole.USER)).build());

        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(RECOVER_EMAIL))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:recover:" + RECOVER_EMAIL)));
        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(RECOVER_EMAIL), any(SendOtpEvent.class));
    }

    @Test
    @DisplayName("TC_AUTH_023: Send Recovery OTP with non-registered email returns 404 Not Found")
    void testTC_AUTH_023_SendRecoveryOtp_NonRegisteredUser() throws Exception {
        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest("unknown.user@gmail.com"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("user not found with email: unknown.user@gmail.com"));
    }

    @Test
    @DisplayName("TC_AUTH_024: Send Recovery OTP with null email returns 409 Conflict")
    void testTC_AUTH_024_SendRecoveryOtp_NullEmail() throws Exception {
        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(null))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("email is required"));
    }

    @Test
    @DisplayName("TC_AUTH_025: Send Recovery OTP during active cooldown returns 409 Conflict")
    void testTC_AUTH_025_SendRecoveryOtp_Cooldown() throws Exception {
        userRepository.save(User.builder().email(RECOVER_EMAIL).role(Set.of(UserRole.USER)).build());

        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(RECOVER_EMAIL))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(RECOVER_EMAIL))))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("TC_AUTH_026: Account Recovery with valid OTP updates phone in database")
    void testTC_AUTH_026_RecoverAccount_Success() throws Exception {
        userRepository.save(User.builder().email(RECOVER_EMAIL).phone("1111111111").role(Set.of(UserRole.USER)).build());

        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);
        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(RECOVER_EMAIL))))
                .andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(RECOVER_EMAIL), captor.capture());
        String plainOtp = CryptoUtil.decrypt(captor.getValue().getOtp(), payloadEncryptionKey);

        RecoverAccountRequest recoverReq = new RecoverAccountRequest(RECOVER_EMAIL, plainOtp, "9876543210");
        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(recoverReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        User updatedUser = userRepository.findByEmail(RECOVER_EMAIL).orElseThrow();
        assertEquals("9876543210", updatedUser.getPhone());
        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:recover:" + RECOVER_EMAIL)));
    }

    @Test
    @DisplayName("TC_AUTH_027: Account Recovery with invalid OTP returns 409 Conflict")
    void testTC_AUTH_027_RecoverAccount_InvalidOtp() throws Exception {
        userRepository.save(User.builder().email(RECOVER_EMAIL).phone("1111111111").role(Set.of(UserRole.USER)).build());

        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(RECOVER_EMAIL))))
                .andExpect(status().isOk());

        RecoverAccountRequest recoverReq = new RecoverAccountRequest(RECOVER_EMAIL, "000000", "9876543210");
        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(recoverReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));
    }

    @Test
    @DisplayName("TC_AUTH_028: Account Recovery with phone already in use returns 409 Conflict and preserves valid OTP")
    void testTC_AUTH_028_RecoverAccount_PhoneAlreadyInUse() throws Exception {
        userRepository.save(User.builder().email(RECOVER_EMAIL).phone("1111111111").role(Set.of(UserRole.USER)).build());
        userRepository.save(User.builder().email("other.user@gmail.com").phone("9999988888").role(Set.of(UserRole.USER)).build());

        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);
        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(RECOVER_EMAIL))))
                .andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(RECOVER_EMAIL), captor.capture());
        String plainOtp = CryptoUtil.decrypt(captor.getValue().getOtp(), payloadEncryptionKey);

        RecoverAccountRequest recoverReq = new RecoverAccountRequest(RECOVER_EMAIL, plainOtp, "9999988888");
        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(recoverReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("phone number 9999988888 is already in use"));

        // Valid OTP must NOT have been burned
        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:recover:" + RECOVER_EMAIL)));

        // Retrying with a free phone number using the same OTP succeeds
        RecoverAccountRequest retryReq = new RecoverAccountRequest(RECOVER_EMAIL, plainOtp, "9876543210");
        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(retryReq)))
                .andExpect(status().isOk());

        userRepository.findByEmail("other.user@gmail.com").ifPresent(userRepository::delete);
    }

    @Test
    @DisplayName("TC_AUTH_029: Account Recovery for non-existent user returns 404 Not Found without burning OTP")
    void testTC_AUTH_029_RecoverAccount_UserNotFound() throws Exception {
        String nonExistent = "ghost.user@gmail.com";
        redisTemplate.opsForValue().set("otp:hash:recover:" + nonExistent, "dummyhash");

        RecoverAccountRequest recoverReq = new RecoverAccountRequest(nonExistent, "123456", "9876543210");
        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(recoverReq)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("user not found with email: " + nonExistent));

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:recover:" + nonExistent)));
        redisTemplate.delete("otp:hash:recover:" + nonExistent);
    }

    @Test
    @DisplayName("TC_AUTH_030: Account Recovery with null fields returns 409 Conflict")
    void testTC_AUTH_030_RecoverAccount_NullFields() throws Exception {
        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RecoverAccountRequest(null, null, null))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));
    }

    @Test
    @DisplayName("TC_AUTH_031: Refresh token issues new ACCESS and REFRESH tokens with expected claims")
    void testTC_AUTH_031_RefreshToken_Success() throws Exception {
        User user = userRepository.save(User.builder()
                .email(TEST_EMAIL)
                .phone("9876543210")
                .role(Set.of(UserRole.USER))
                .build());
        String refreshToken = jwtService.generateRefreshToken(user);
        assertTrue(jwtService.isRefreshTokenValid(refreshToken));

        MvcResult result = mockMvc.perform(post("/api/users/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.isNewUser").value(false))
                .andExpect(jsonPath("$.user.email").value(TEST_EMAIL))
                .andReturn();

        AuthResponse authResponse = objectMapper.readValue(result.getResponse().getContentAsString(), AuthResponse.class);
        assertFalse(authResponse.isNewUser());
        var claims = jwtService.extractAllClaims(authResponse.getAccessToken());
        assertEquals("ACCESS", claims.get("token_type", String.class));
        assertEquals(TEST_EMAIL, claims.get("email", String.class));
        assertEquals("9876543210", claims.get("phone", String.class));
        assertEquals("REFRESH", jwtService.extractAllClaims(authResponse.getRefreshToken()).get("token_type", String.class));
    }

    @Test
    @DisplayName("TC_AUTH_032: Refresh endpoint rejects an ACCESS token")
    void testTC_AUTH_032_RefreshToken_RejectsAccessToken() throws Exception {
        User user = userRepository.save(User.builder()
                .email(TEST_EMAIL)
                .role(Set.of(UserRole.USER))
                .build());
        String accessToken = jwtService.generateAccessToken(user);
        assertFalse(jwtService.isRefreshTokenValid(accessToken));

        mockMvc.perform(post("/api/users/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(accessToken))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired refresh token"));
    }

    @Test
    @DisplayName("TC_AUTH_033: Refresh endpoint rejects blank or invalid refresh token")
    void testTC_AUTH_033_RefreshToken_BlankOrInvalid() throws Exception {
        mockMvc.perform(post("/api/users/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest("   "))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("refresh token is required"));

        mockMvc.perform(post("/api/users/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest("not.a.jwt"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired refresh token"));
    }

    @Test
    @DisplayName("TC_AUTH_034: Account Recovery validates newPhone format and blank values")
    void testTC_AUTH_034_RecoverAccount_InvalidPhone() throws Exception {
        userRepository.save(User.builder().email(RECOVER_EMAIL).phone("1111111111").role(Set.of(UserRole.USER)).build());

        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RecoverAccountRequest(RECOVER_EMAIL, "123456", "   "))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("newPhone is required"));

        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RecoverAccountRequest(RECOVER_EMAIL, "123456", "abc-123"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid phone number format"));
    }

    @Test
    @DisplayName("TC_AUTH_035: Correct OTP succeeds after 2 wrong attempts and blank OTPs do not increment counter")
    void testTC_AUTH_035_VerifyOtp_NoOffByOneAfterWrongAttempts() throws Exception {
        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(TEST_EMAIL))))
                .andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("notification-otp-topic"), eq(TEST_EMAIL), captor.capture());
        String plainOtp = CryptoUtil.decrypt(captor.getValue().getOtp(), payloadEncryptionKey);

        // 2 wrong attempts + 1 blank attempt
        for (int i = 1; i <= 2; i++) {
            mockMvc.perform(post("/api/users/auth/verify-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, "00000" + i))))
                    .andExpect(status().isConflict());
        }
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, "   "))))
                .andExpect(status().isConflict());

        assertEquals("2", redisTemplate.opsForValue().get("otp:attempts:login:" + TEST_EMAIL));

        // 3rd real attempt with correct OTP must succeed
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(TEST_EMAIL, plainOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    @DisplayName("TC_AUTH_036: Daily quota TTL is set atomically and Kafka failure rolls back Redis OTP state")
    void testTC_AUTH_036_DailyQuotaTtlAndKafkaRollback() throws Exception {
        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(TEST_EMAIL))))
                .andExpect(status().isOk());

        Long dailyTtl = redisTemplate.getExpire("otp:daily:login:" + TEST_EMAIL);
        assertNotNull(dailyTtl);
        assertTrue(dailyTtl > 0, "otp:daily:login key must have positive TTL");

        String failEmail = "kafka.fail@gmail.com";
        when(kafkaTemplate.send(anyString(), eq(failEmail), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Broker unavailable")));

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(failEmail))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("failed to send OTP notification, please try again"));

        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:login:" + failEmail)));
        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:cooldown:login:" + failEmail)));
        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:daily:login:" + failEmail)));
    }

    @Test
    @DisplayName("TC_AUTH_037: Bike case-insensitive lookup/delete, null guards, Mongo indexes, UserService & admin header guard")
    void testTC_AUTH_037_BikeCaseMismatchAndUserServiceAndAdminGuard() throws Exception {
        userRepository.save(User.builder().email(TEST_EMAIL).role(Set.of(UserRole.USER)).build());
        // Insert legacy mixed-case Bike document directly
        bikeRepository.save(Bike.builder().brand("Honda").model("CB350").user(TEST_EMAIL).build());

        Bike found = bikeService.getUserBike("  " + TEST_EMAIL.toUpperCase(Locale.ROOT), "honda", "cb350");
        assertNotNull(found);
        assertEquals("CB350", found.getModel());

        assertThrows(BusinessContextException.class, () -> bikeService.saveBike(TEST_EMAIL, new BikeRequest(" ", "Model")));
        assertThrows(BusinessContextException.class, () -> bikeService.fetchBike("   "));

        bikeService.deleteBike(TEST_EMAIL, new BikeRequest("HONDA", "cb350"));
        assertTrue(bikeRepository.findByUser(TEST_EMAIL).isEmpty());

        boolean hasCompoundIdx = mongoTemplate.indexOps(Bike.class).getIndexInfo().stream()
                .anyMatch(idx -> "user_brand_model_idx".equals(idx.getName()) && idx.isUnique());
        assertTrue(hasCompoundIdx, "Bike collection must have unique user_brand_model_idx index");

        // UserService email normalization + updateUser
        UserResponse fetched = userService.getUser("  " + TEST_EMAIL.toUpperCase(Locale.ROOT) + " ");
        assertEquals(TEST_EMAIL, fetched.getEmail());

        mockMvc.perform(put("/api/users/profile")
                        .header("X-User-Email", TEST_EMAIL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(UserRequest.builder().firstname("Rajat").lastname("Kumar").build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Rajat"));

        // Direct admin endpoints require X-User-Role: ROLE_ADMIN
        mockMvc.perform(get("/api/users"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/users").header("X-User-Role", "ROLE_ADMIN"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("TC_AUTH_038: Login OTP and Recovery OTP use isolated Redis namespaces and cannot be redeemed cross-flow")
    void testTC_AUTH_038_OtpPurposeNamespaceIsolation() throws Exception {
        userRepository.save(User.builder().email(RECOVER_EMAIL).phone("1111111111").role(Set.of(UserRole.USER)).build());

        // Request login OTP first, then recovery OTP immediately — cooldowns must be independent
        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(RECOVER_EMAIL))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/users/auth/recover/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new EmailOtpRequest(RECOVER_EMAIL))))
                .andExpect(status().isOk());

        ArgumentCaptor<SendOtpEvent> captor = ArgumentCaptor.forClass(SendOtpEvent.class);
        verify(kafkaTemplate, times(2)).send(eq("notification-otp-topic"), eq(RECOVER_EMAIL), captor.capture());
        List<SendOtpEvent> events = captor.getAllValues();
        String loginOtp = CryptoUtil.decrypt(events.get(0).getOtp(), payloadEncryptionKey);
        String recoveryOtp = CryptoUtil.decrypt(events.get(1).getOtp(), payloadEncryptionKey);

        // Login OTP must NOT work on /auth/recover
        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RecoverAccountRequest(RECOVER_EMAIL, loginOtp, "9876543210"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));
        assertEquals("1111111111", userRepository.findByEmail(RECOVER_EMAIL).orElseThrow().getPhone());

        // Recovery OTP must NOT work on /auth/verify-otp
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(RECOVER_EMAIL, recoveryOtp))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("invalid or expired OTP"));

        // Each OTP succeeds on its own flow
        mockMvc.perform(post("/api/users/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VerifyOtpRequest(RECOVER_EMAIL, loginOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RecoverAccountRequest(RECOVER_EMAIL, recoveryOtp, "9876543210"))))
                .andExpect(status().isOk());
        assertEquals("9876543210", userRepository.findByEmail(RECOVER_EMAIL).orElseThrow().getPhone());
    }
}
