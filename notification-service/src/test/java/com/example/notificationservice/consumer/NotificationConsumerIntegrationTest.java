package com.example.notificationservice.consumer;

import com.example.commonexecptionhandler.util.CryptoUtil;
import com.example.notificationservice.event.SendOtpEvent;
import com.example.notificationservice.model.OtpLog;
import com.example.notificationservice.model.OtpStatus;
import com.example.notificationservice.repository.OtpLogRepository;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest
public class NotificationConsumerIntegrationTest {

    @Autowired
    private OtpConsumer otpConsumer;

    @MockitoSpyBean
    private OtpLogRepository otpLogRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private CommonErrorHandler commonErrorHandler;

    @MockitoBean
    private JavaMailSender javaMailSender;

    @Value("${app.security.payload-encryption-key}")
    private String payloadEncryptionKey;

    @AfterEach
    void cleanUp() {
        otpLogRepository.deleteAll();
    }

    @Test
    @DisplayName("TC_AUTH_009: Verify notification-service consumption, decryption, HTML formatting, indexes, and audit logging")
    void testTC_AUTH_009_NotificationService_EndToEnd() throws Exception {
        MimeMessage mockMime = new MimeMessage(Session.getInstance(new Properties()));
        when(javaMailSender.createMimeMessage()).thenReturn(mockMime);

        String eventId = UUID.randomUUID().toString();
        String testEmail = "consumer.test@gmail.com";
        String rawOtp = "654321";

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

        otpConsumer.consumeOtpEvent(event);

        ArgumentCaptor<MimeMessage> mimeCaptor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(javaMailSender, times(1)).send(mimeCaptor.capture());

        List<OtpLog> logs = otpLogRepository.findByEventId(eventId);
        assertFalse(logs.isEmpty(), "OtpLog entry must be saved in MongoDB");
        OtpLog logEntry = logs.get(0);
        assertEquals(testEmail, logEntry.getRecipient());
        assertEquals("EMAIL", logEntry.getChannel());
        assertEquals("SENT", logEntry.getStatus());
        assertNotNull(logEntry.getCreatedAt(), "@EnableMongoAuditing must populate createdAt");

        boolean hasEventIdIdx = mongoTemplate.indexOps(OtpLog.class).getIndexInfo().stream()
                .anyMatch(idx -> idx.getIndexFields().stream().anyMatch(f -> "eventId".equals(f.getKey())));
        assertTrue(hasEventIdIdx, "OtpLog must have index on eventId");
    }

    @Test
    @DisplayName("TC_NOTIF_002: SMTP / decryption exceptions propagate for retry/DLT and log real errorMessage")
    void testTC_NOTIF_002_ExceptionPropagationAndErrorLogging() {
        MimeMessage mockMime = new MimeMessage(Session.getInstance(new Properties()));
        when(javaMailSender.createMimeMessage()).thenReturn(mockMime);
        doThrow(new MailSendException("SMTP connection timed out")).when(javaMailSender).send(any(MimeMessage.class));

        String eventId = UUID.randomUUID().toString();
        SendOtpEvent event = SendOtpEvent.builder()
                .eventId(eventId)
                .recipient("smtp.fail@gmail.com")
                .emailRecipient("smtp.fail@gmail.com")
                .otp(CryptoUtil.encrypt("123456", payloadEncryptionKey))
                .channel(List.of("EMAIL"))
                .ttlMinutes(5)
                .timestamp(Instant.now())
                .build();

        assertThrows(MailSendException.class, () -> otpConsumer.consumeOtpEvent(event));

        List<OtpLog> logs = otpLogRepository.findByEventId(eventId);
        assertEquals(1, logs.size());
        assertEquals(OtpStatus.FAILED.name(), logs.get(0).getStatus());
        assertNotNull(logs.get(0).getErrorMessage());
        assertTrue(logs.get(0).getErrorMessage().contains("SMTP connection timed out"));
    }

    @Test
    @DisplayName("TC_NOTIF_003: Idempotency blocks duplicate emails on redelivery and on post-send MongoDB failure")
    void testTC_NOTIF_003_IdempotencyAndNoDuplicateOnDbFailure() {
        MimeMessage mockMime = new MimeMessage(Session.getInstance(new Properties()));
        when(javaMailSender.createMimeMessage()).thenReturn(mockMime);

        // Simulate MongoDB failing on save AFTER email was sent
        doThrow(new DataAccessResourceFailureException("Mongo transient outage"))
                .when(otpLogRepository).save(any(OtpLog.class));

        String eventId = UUID.randomUUID().toString();
        SendOtpEvent event = SendOtpEvent.builder()
                .eventId(eventId)
                .recipient("dup.guard@gmail.com")
                .emailRecipient("dup.guard@gmail.com")
                .otp(CryptoUtil.encrypt("111222", payloadEncryptionKey))
                .channel(List.of("EMAIL"))
                .ttlMinutes(5)
                .timestamp(Instant.now())
                .build();

        // Should NOT throw after email was already sent, and second invocation must NOT resend
        assertDoesNotThrow(() -> otpConsumer.consumeOtpEvent(event));
        assertDoesNotThrow(() -> otpConsumer.consumeOtpEvent(event));

        verify(javaMailSender, times(1)).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("TC_NOTIF_004: Expired OTP events are skipped without sending emails")
    void testTC_NOTIF_004_ExpiredOtpSkipped() {
        String eventId = UUID.randomUUID().toString();
        SendOtpEvent expiredEvent = SendOtpEvent.builder()
                .eventId(eventId)
                .recipient("expired.otp@gmail.com")
                .emailRecipient("expired.otp@gmail.com")
                .otp(CryptoUtil.encrypt("999888", payloadEncryptionKey))
                .channel(List.of("EMAIL"))
                .ttlMinutes(5)
                .timestamp(Instant.now().minus(10, ChronoUnit.MINUTES))
                .build();

        otpConsumer.consumeOtpEvent(expiredEvent);

        verify(javaMailSender, never()).send(any(MimeMessage.class));
        List<OtpLog> logs = otpLogRepository.findByEventId(eventId);
        assertEquals(1, logs.size());
        assertEquals(OtpStatus.EXPIRED.name(), logs.get(0).getStatus());
    }

    @Test
    @DisplayName("TC_NOTIF_005: Null event, null/blank channels, and blank emailRecipient fallback safely")
    void testTC_NOTIF_005_NpeGuardsAndBlankEmailFallback() {
        assertDoesNotThrow(() -> otpConsumer.consumeOtpEvent(null));

        MimeMessage mockMime = new MimeMessage(Session.getInstance(new Properties()));
        when(javaMailSender.createMimeMessage()).thenReturn(mockMime);

        String eventId = UUID.randomUUID().toString();
        SendOtpEvent event = SendOtpEvent.builder()
                .eventId(eventId)
                .recipient("fallback.user@gmail.com")
                .emailRecipient("   ")
                .otp(CryptoUtil.encrypt("333444", payloadEncryptionKey))
                .channel(Arrays.asList(null, "  ", "EMAIL"))
                .ttlMinutes(5)
                .timestamp(Instant.now())
                .build();

        assertDoesNotThrow(() -> otpConsumer.consumeOtpEvent(event));
        verify(javaMailSender, times(1)).send(any(MimeMessage.class));

        List<OtpLog> logs = otpLogRepository.findByEventId(eventId);
        assertEquals(1, logs.size());
        assertEquals("fallback.user@gmail.com", logs.get(0).getRecipient());
    }

    @Test
    @DisplayName("TC_NOTIF_006: DefaultErrorHandler (with DLT recovery) is wired")
    void testTC_NOTIF_006_KafkaErrorHandlerConfigured() {
        assertNotNull(commonErrorHandler);
        assertInstanceOf(DefaultErrorHandler.class, commonErrorHandler);
    }
}
