package com.example.notificationservice.service;

import com.example.notificationservice.event.SendOtpEvent;
import org.springframework.stereotype.Service;

@Service
public interface OtpSenderService
{
    String getChannelName();
    boolean send(SendOtpEvent event);
}
