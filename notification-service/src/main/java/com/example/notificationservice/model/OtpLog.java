package com.example.notificationservice.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Document(collection = "otp_logs")
public class OtpLog
{
    private String id;
    private String eventId;
    private String recipient;
    private String channel;
    private String status;
    private String errorMessage;
    @CreatedDate
    private LocalDateTime createdAt;

}
