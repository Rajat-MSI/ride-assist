package com.example.notificationservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.notificationservice.event.SendOtpEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class EmailOtpSenderService implements OtpSenderService
{
    @Autowired(required = false)
    private JavaMailSender mailSender;
    @Value("${spring.mail.username}")
    private String mail;
    @Value("${spring.mail.password}")
    private String password;

    @Override
    public String getChannelName()
    {
        return "EMAIL";
    }

    @Override
    public boolean send(SendOtpEvent event)
    {
        String targetEmail = event.getEmailRecipient() != null ? event.getEmailRecipient() : event.getRecipient();
        if(mailSender == null || password.isEmpty() || password.isBlank())
        {
            throw new BusinessContextException("failed to fetch mail details");
        }

        try
        {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(mail);
            message.setTo(targetEmail);
            message.setSubject("RideAssist Verification Code");
            String emailText = "Your RideAssist account access OTP is: " + event.getOtp() + "\n" +
                    "this code expires in " + event.getTtlMinutes() + " minutes. Do not share it with anyone";

            message.setText(emailText);
            mailSender.send(message);
            return true;
        }
        catch (Exception e)
        {
            log.error("failed to send recovery email OTP ot [{}]: {}",targetEmail,e.getMessage());
            return false;
        }
    }
}
