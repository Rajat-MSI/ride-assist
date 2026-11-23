package com.example.notificationservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.util.CryptoUtil;
import com.example.notificationservice.event.SendOtpEvent;
import com.mongodb.client.internal.Crypt;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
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
    @Value("${app.security.payload-encryption-key}")
    private String payloadEncryptionKey;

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
            String plainOtp = CryptoUtil.decrypt(event.getOtp(), payloadEncryptionKey);
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage,"UTF-8");
            helper.setFrom(new InternetAddress(mail,"Ride Assist"));
            helper.setSubject("RideAssist Verification Code");
            String emailText = "Hi there,\nYour RideAssist account access OTP is: <strong>" + plainOtp + "</strong>\n" +
                    "this code expires in <strong>" + event.getTtlMinutes() + " minutes</strong>, Do not share it with anyone";
            helper.setText(emailText,true);
            helper.setTo(new InternetAddress(targetEmail));
            mailSender.send(mimeMessage);
            return true;
        }
        catch (Exception e)
        {
            log.error("failed to send email OTP ot [{}]: {}",targetEmail,e.getMessage());
            return false;
        }
    }
}
