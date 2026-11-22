package com.example.notificationservice.consumer;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.notificationservice.event.SendOtpEvent;
import com.example.notificationservice.model.OtpLog;
import com.example.notificationservice.model.OtpStatus;
import com.example.notificationservice.repository.OtpLogRepository;
import com.example.notificationservice.service.OtpSenderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
public class OtpConsumer
{
    private final Map<String, OtpSenderService> senderServiceMap;

    @Autowired
    private OtpLogRepository otpLogRepository;

    public OtpConsumer(List<OtpSenderService> senderServices)
    {
        this.senderServiceMap = senderServices.stream()
                .collect(Collectors.toMap(
                   s -> s.getChannelName().toUpperCase(), Function.identity()
                ));
    }

    @KafkaListener(topics = "notification-otp-topic",groupId = "notification-service-group")
    public void consumeOtpEvent(SendOtpEvent event)
    {
        if (event.getChannel() == null || event.getChannel().isEmpty())
        {
            log.warn("channel {} are not specified for notification-otp-topic: ",event.getEventId());
            return;
        }
        for(String channel : event.getChannel())
        {
            String channelKey = channel.toUpperCase();
            OtpSenderService senderService = senderServiceMap.get(channelKey);
            if(senderService == null)
            {
                log.warn("no sender configured for channel");
                continue;
            }

            boolean isSuccess = false;
            String errorMessage = null;

            try
            {
                isSuccess = senderService.send(event);
            }
            catch (Exception ex)
            {
                log.error("failed to send OTP via [{}]: {}",channel,ex.getMessage());
                errorMessage = ex.getMessage();
            }
            saveDeliveryLog(event, channel, isSuccess, errorMessage);
        }
    }

    private void saveDeliveryLog(SendOtpEvent event, String channel, boolean success, String error)
    {
        OtpLog logEntry = OtpLog.builder()
                .eventId(event.getEventId())
                .recipient(event.getEmailRecipient() != null ? event.getEmailRecipient() : event.getRecipient())
                .channel(channel)
                .status(success ? OtpStatus.SENT.name() : OtpStatus.FAILED.name())
                .errorMessage(error)
                .createdAt(LocalDateTime.now())
                .build();
        otpLogRepository.save(logEntry);
    }
}
