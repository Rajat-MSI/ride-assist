package com.example.notificationservice.consumer;

import com.example.notificationservice.event.SendOtpEvent;
import com.example.notificationservice.model.OtpLog;
import com.example.notificationservice.model.OtpStatus;
import com.example.notificationservice.repository.OtpLogRepository;
import com.example.notificationservice.service.OtpSenderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
public class OtpConsumer
{
    private static final int MAX_LOCAL_DEDUP_CACHE_SIZE = 10_000;

    private final Map<String, OtpSenderService> senderServiceMap;
    private final Map<String, Boolean> locallySentCache = Collections.synchronizedMap(
            new LinkedHashMap<>(128, 0.75f, true)
            {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest)
                {
                    return size() > MAX_LOCAL_DEDUP_CACHE_SIZE;
                }
            });

    @Autowired
    private OtpLogRepository otpLogRepository;

    public OtpConsumer(List<OtpSenderService> senderServices)
    {
        this.senderServiceMap = senderServices.stream()
                .collect(Collectors.toMap(
                        s -> s.getChannelName().toUpperCase(Locale.ROOT), Function.identity()
                ));
    }

    @KafkaListener(
            topics = "notification-otp-topic",
            groupId = "${spring.kafka.consumer.group-id:notification-service-group}"
    )
    public void consumeOtpEvent(SendOtpEvent event)
    {
        if (event == null)
        {
            log.warn("Received null/tombstone record on notification-otp-topic, skipping");
            return;
        }
        if (event.getChannel() == null || event.getChannel().isEmpty())
        {
            log.warn("Channels are not specified for notification-otp-topic event [{}]", event.getEventId());
            return;
        }

        if (isExpired(event))
        {
            log.warn("Skipping expired OTP event [{}] (timestamp={}, ttlMinutes={})",
                    event.getEventId(), event.getTimestamp(), event.getTtlMinutes());
            saveExpiredLogs(event);
            return;
        }

        for (String channel : event.getChannel())
        {
            if (channel == null || channel.isBlank())
            {
                log.warn("Skipping null/blank channel entry for event [{}]", event.getEventId());
                continue;
            }
            String channelKey = channel.trim().toUpperCase(Locale.ROOT);
            OtpSenderService senderService = senderServiceMap.get(channelKey);
            if (senderService == null)
            {
                log.warn("No sender configured for channel [{}]", channelKey);
                continue;
            }

            if (isAlreadySent(event.getEventId(), channelKey))
            {
                log.info("Skipping duplicate OTP delivery for event [{}] on channel [{}]", event.getEventId(), channelKey);
                continue;
            }

            boolean isSuccess;
            try
            {
                isSuccess = senderService.send(event);
            }
            catch (RuntimeException ex)
            {
                log.error("Failed to send OTP via [{}] for event [{}]: {}", channelKey, event.getEventId(), ex.getMessage(), ex);
                saveDeliveryLogSafely(event, channelKey, OtpStatus.FAILED, ex.getMessage());
                throw ex;
            }

            if (isSuccess)
            {
                markLocallySent(event.getEventId(), channelKey);
                saveDeliveryLogSafely(event, channelKey, OtpStatus.SENT, null);
            }
            else
            {
                String failureMessage = "Sender returned false for channel " + channelKey;
                saveDeliveryLogSafely(event, channelKey, OtpStatus.FAILED, failureMessage);
                throw new IllegalStateException(failureMessage);
            }
        }
    }

    private boolean isExpired(SendOtpEvent event)
    {
        if (event.getTimestamp() == null || event.getTtlMinutes() <= 0)
        {
            return false;
        }
        Instant expiresAt = event.getTimestamp().plus(Duration.ofMinutes(event.getTtlMinutes()));
        return Instant.now().isAfter(expiresAt);
    }

    private boolean isAlreadySent(String eventId, String channelKey)
    {
        if (eventId == null || eventId.isBlank())
        {
            return false;
        }
        String cacheKey = eventId + ":" + channelKey;
        if (Boolean.TRUE.equals(locallySentCache.get(cacheKey)))
        {
            return true;
        }
        return otpLogRepository.existsByEventIdAndChannelAndStatus(eventId, channelKey, OtpStatus.SENT.name());
    }

    private void markLocallySent(String eventId, String channelKey)
    {
        if (eventId != null && !eventId.isBlank())
        {
            locallySentCache.put(eventId + ":" + channelKey, Boolean.TRUE);
        }
    }

    private void saveExpiredLogs(SendOtpEvent event)
    {
        for (String channel : event.getChannel())
        {
            if (channel == null || channel.isBlank())
            {
                continue;
            }
            String channelKey = channel.trim().toUpperCase(Locale.ROOT);
            if (!isAlreadySent(event.getEventId(), channelKey))
            {
                saveDeliveryLogSafely(event, channelKey, OtpStatus.EXPIRED, "OTP event expired before delivery");
            }
        }
    }

    private void saveDeliveryLogSafely(SendOtpEvent event, String channel, OtpStatus status, String error)
    {
        try
        {
            OtpLog logEntry = OtpLog.builder()
                    .eventId(event.getEventId())
                    .recipient(resolveRecipient(event))
                    .channel(channel)
                    .status(status.name())
                    .errorMessage(error)
                    .build();
            otpLogRepository.save(logEntry);
        }
        catch (Exception dbEx)
        {
            // Never trigger Kafka listener retries after a successful send just because audit persistence failed
            log.error("Failed to persist OtpLog for event [{}] status [{}]: {}",
                    event.getEventId(), status, dbEx.getMessage(), dbEx);
        }
    }

    private String resolveRecipient(SendOtpEvent event)
    {
        if (event.getEmailRecipient() != null && !event.getEmailRecipient().isBlank())
        {
            return event.getEmailRecipient().trim();
        }
        return event.getRecipient();
    }
}
