package com.example.notificationservice.consumer;

import com.example.commonexecptionhandler.util.CryptoUtil;
import com.example.notificationservice.event.SendOtpEvent;
import com.example.notificationservice.model.OtpLog;
import com.example.notificationservice.repository.OtpLogRepository;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@SpringBootTest
public class NotificationConsumerIntegrationTest {

    @Autowired
    private OtpConsumer otpConsumer;

    @Autowired
    private OtpLogRepository otpLogRepository;

    @MockitoBean
    private JavaMailSender javaMailSender;

    @Value("${app.security.payload-encryption-key}")
    private String payloadEncryptionKey;

    @Test
    @DisplayName("TC_AUTH_009: Verify notification-service consumption, decryption, and audit logging")
    void testTC_AUTH_009_NotificationService_EndToEnd() {
        MimeMessage mockMime = new MimeMessage(Session.getInstance(new Properties()));
        when(javaMailSender.createMimeMessage()).thenReturn(mockMime);

        String eventId = UUID.randomUUID().toString();
        String testEmail = "consumer.test@gmail.com";
        String rawOtp = "654321";

        // Encrypt OTP using AES-256-GCM as producer does
        String encryptedOtp = CryptoUtil.encrypt(rawOtp, payloadEncryptionKey);

        SendOtpEvent event = SendOtpEvent.builder()
                .eventId(eventId)
                .recipient(testEmail)
                .emailRecipient(testEmail)
                .otp(encryptedOtp)
                .channel(List.of("EMAIL"))
                .ttlMinutes(5)
                .timestamp(Instant.now())
                .build();

        // Trigger consumer execution directly
        otpConsumer.consumeOtpEvent(event);

        List<OtpLog> logs = otpLogRepository.findByEventId(eventId);
        assertFalse(logs.isEmpty(), "OtpLog entry must be saved in MongoDB");
        OtpLog logEntry = logs.get(0);
        assertEquals(testEmail, logEntry.getRecipient());
        assertEquals("EMAIL", logEntry.getChannel());
        assertEquals("SENT", logEntry.getStatus());

        // Clean up test log
        otpLogRepository.delete(logEntry);
    }
}
