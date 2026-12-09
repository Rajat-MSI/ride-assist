package com.example.notificationservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.util.CryptoUtil;
import com.example.notificationservice.event.SendOtpEvent;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.io.UnsupportedEncodingException;

@Slf4j
@Service
public class EmailOtpSenderService implements OtpSenderService
{
    @Autowired(required = false)
    private JavaMailSender mailSender;
    @Value("${spring.mail.username:}")
    private String mail;
    @Value("${spring.mail.password:}")
    private String password;
    @Value("${app.security.payload-encryption-key:}")
    private String payloadEncryptionKey;

    @Override
    public String getChannelName()
    {
        return "EMAIL";
    }

    @Override
    public boolean send(SendOtpEvent event)
    {
        if (event == null)
        {
            throw new IllegalArgumentException("OTP event must not be null");
        }

        String targetEmail = resolveTargetEmail(event);
        if (targetEmail == null)
        {
            throw new BusinessContextException("target email recipient is missing");
        }
        if (mailSender == null || mail == null || mail.isBlank() || password == null || password.isBlank())
        {
            throw new BusinessContextException("failed to fetch mail details");
        }
        if (payloadEncryptionKey == null || payloadEncryptionKey.isBlank())
        {
            throw new BusinessContextException("payload encryption key is not configured");
        }

        final String plainOtp;
        try
        {
            plainOtp = CryptoUtil.decrypt(event.getOtp(), payloadEncryptionKey);
        }
        catch (RuntimeException ex)
        {
            throw new IllegalArgumentException("Failed to decrypt OTP payload: " + ex.getMessage(), ex);
        }

        try
        {
            InternetAddress toAddress = new InternetAddress(targetEmail, true);
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, "UTF-8");
            helper.setFrom(new InternetAddress(mail, "Ride Assist"));
            helper.setSubject("RideAssist Verification Code");
            String emailText = "Hi there,<br/>Your RideAssist account access OTP is: <strong>" + plainOtp + "</strong><br/>"
                    + "this code expires in <strong>" + event.getTtlMinutes() + " minutes</strong>, Do not share it with anyone";
            helper.setText(emailText, true);
            helper.setTo(toAddress);
            mailSender.send(mimeMessage);
            return true;
        }
        catch (AddressException ex)
        {
            log.error("Invalid recipient email address [{}]: {}", targetEmail, ex.getMessage());
            throw new IllegalArgumentException("Invalid recipient email address: " + targetEmail, ex);
        }
        catch (MessagingException | UnsupportedEncodingException ex)
        {
            log.error("Failed to compose/send email OTP to [{}]: {}", targetEmail, ex.getMessage(), ex);
            throw new MailSendException("Failed to send email OTP to " + targetEmail, ex);
        }
    }

    private String resolveTargetEmail(SendOtpEvent event)
    {
        if (event.getEmailRecipient() != null && !event.getEmailRecipient().isBlank())
        {
            return event.getEmailRecipient().trim();
        }
        if (event.getRecipient() != null && !event.getRecipient().isBlank())
        {
            return event.getRecipient().trim();
        }
        return null;
    }
}
