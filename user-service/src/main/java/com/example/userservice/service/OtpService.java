package com.example.userservice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class OtpService
{
    private static final long OTP_VALIDITY_SECONDS = 300; // 5 minutes
    private static final SecureRandom RANDOM = new SecureRandom();

    private record OtpEntry(String otp, Instant expiryTime) {}

    // Key can be phone number or email address
    private final Map<String, OtpEntry> otpStore = new ConcurrentHashMap<>();

    // Generates a 6-digit OTP, stores it with expiry, and returns it
    public String generateOtp(String target)
    {
        // 6-digit random number (100000 - 999999)
        if(!otpStore.isEmpty())
        {
            otpStore.clear();
        }

        String otp = String.valueOf(100000 + RANDOM.nextInt(900000));
        Instant expiry = Instant.now().plusSeconds(OTP_VALIDITY_SECONDS);
        otpStore.put(target, new OtpEntry(otp, expiry));

        log.info("Generated OTP [{}] for target [{}] (expires in 5 minutes)", otp, target);
        return otp;
    }

    // Validates the OTP against the target (phone or email) and removes it upon success
    public boolean validateOtp(String target, String otp)
    {
        if (target == null || otp == null)
        {
            return false;
        }

        OtpEntry entry = otpStore.get(target);
        if (entry == null)
        {
            log.warn("No OTP record found for target [{}]", target);
            return false;
        }

        if (Instant.now().isAfter(entry.expiryTime()))
        {
            log.warn("OTP for target [{}] has expired", target);
            otpStore.remove(target);
            return false;
        }

        if (entry.otp().equals(otp.trim()))
        {
            log.info("OTP validated successfully for target [{}]", target);
            otpStore.remove(target); // Single-use OTP
            return true;
        }

        log.warn("Invalid OTP supplied for target [{}]", target);
        return false;
    }

    // Clear expired entries periodically or on demand
    public void removeOtp(String target)
    {
        otpStore.remove(target);
    }
}
