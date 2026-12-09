package com.example.notificationservice.repository;

import com.example.notificationservice.model.OtpLog;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OtpLogRepository extends MongoRepository<OtpLog, String>
{
    List<OtpLog> findByRecipient(String recipient);

    List<OtpLog> findByEventId(String eventId);

    boolean existsByEventIdAndChannelAndStatus(String eventId, String channel, String status);
}
