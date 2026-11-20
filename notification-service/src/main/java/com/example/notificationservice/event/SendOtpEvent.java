package com.example.notificationservice.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class SendOtpEvent
{
    private String eventId;
    private String recipient;
    private String emailRecipient;
    private String otp;
    private List<String> channel;
    private int ttlMinutes;
    private Instant timestamp;

}
