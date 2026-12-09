package com.example.notificationservice.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Document(collection = "otp_logs")
public class OtpLog
{
    @Id
    private String id;
    @Indexed
    private String eventId;
    @Indexed
    private String recipient;
    private String channel;
    private String status;
    private String errorMessage;
    @CreatedDate
    private LocalDateTime createdAt;

}
