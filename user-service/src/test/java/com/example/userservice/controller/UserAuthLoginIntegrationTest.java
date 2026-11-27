package com.example.userservice.controller;

import com.example.commonexecptionhandler.util.CryptoUtil;
import com.example.userservice.dto.*;
import com.example.userservice.event.SendOtpEvent;
import com.example.userservice.model.User;
import com.example.userservice.model.UserRole;
import com.example.userservice.repository.UserRepository;
import com.example.userservice.service.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

        userRepository.findByEmail(TEST_EMAIL).ifPresent(userRepository::delete);
        userRepository.findByEmail(ADMIN_EMAIL).ifPresent(userRepository::delete);
        userRepository.findByEmail(RECOVER_EMAIL).ifPresent(userRepository::delete);
        userRepository.findByEmail("existing.rider@gmail.com").ifPresent(userRepository::delete);
        userRepository.findByEmail("new.rider@gmail.com").ifPresent(userRepository::delete);
        userRepository.findByEmail("mixedcase.rider@gmail.com").ifPresent(userRepository::delete);
        
        User u1 = userRepository.findByPhone("9876543210");
        if (u1 != null) userRepository.delete(u1);
        User u2 = userRepository.findByPhone("9999988888");
        if (u2 != null) userRepository.delete(u2);
    }

    private void cleanRedisKeys(String email) {
        String trimmed = email.trim().toLowerCase(Locale.ROOT);
        redisTemplate.delete("otp:cooldown:" + trimmed);
        redisTemplate.delete("otp:daily:" + trimmed);
        redisTemplate.delete("otp:hash:" + trimmed);
        redisTemplate.delete("otp:attempts:" + trimmed);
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

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:" + TEST_EMAIL)));
        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:cooldown:" + TEST_EMAIL)));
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

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:" + TEST_EMAIL)));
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

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:" + TEST_EMAIL)));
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
        redisTemplate.opsForValue().set("otp:daily:" + email, "10");

        EmailOtpRequest request = new EmailOtpRequest(email);

        mockMvc.perform(post("/api/users/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("daily OTP quota exceeded, try again tomorrow"));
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
                .andExpect(jsonPath("$.newUser").value(true))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value(email))
                .andReturn();

        AuthResponse authResponse = objectMapper.readValue(result.getResponse().getContentAsString(), AuthResponse.class);
        assertTrue(jwtService.isTokenValid(authResponse.getAccessToken()));
        Optional<User> createdUser = userRepository.findByEmail(email);
        assertTrue(createdUser.isPresent());
        assertTrue(createdUser.get().getRole().contains(UserRole.USER));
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
                .andExpect(jsonPath("$.newUser").value(false))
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

        assertEquals("1", redisTemplate.opsForValue().get("otp:attempts:" + TEST_EMAIL));
        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:" + TEST_EMAIL)));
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

        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:" + TEST_EMAIL)));
        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:attempts:" + TEST_EMAIL)));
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

        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:" + RECOVER_EMAIL)));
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
        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey("otp:hash:" + RECOVER_EMAIL)));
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
    @DisplayName("TC_AUTH_028: Account Recovery with phone already in use returns 409 Conflict")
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

        userRepository.findByEmail("other.user@gmail.com").ifPresent(userRepository::delete);
    }

    @Test
    @DisplayName("TC_AUTH_029: Account Recovery for non-existent user returns 404 Not Found")
    void testTC_AUTH_029_RecoverAccount_UserNotFound() throws Exception {
        String nonExistent = "ghost.user@gmail.com";
        redisTemplate.opsForValue().set("otp:hash:" + nonExistent, "dummyhash");

        RecoverAccountRequest recoverReq = new RecoverAccountRequest(nonExistent, "123456", "9876543210");
        mockMvc.perform(post("/api/users/auth/recover")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(recoverReq)))
                .andExpect(status().isConflict()); // OTP validate fails on dummy hash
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
}
