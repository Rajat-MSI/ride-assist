package com.example.userservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;

@Slf4j
@Service
public class OtpService
{
//    time for OTP to remain valid in redis before auto-expiring
    private static final Duration OTP_TTL = Duration.ofMinutes(5);
//    time for user to wait before requesting another OTP
    private static final Duration COOLDOWN_TTL = Duration.ofSeconds(120);
//    sliding window for counting daily OTP requests within specified time-interval
    private static final Duration DAILY_QUOTA_TTL = Duration.ofHours(24);
//    max OTPs a single phone/email can request per day
    private static final int MAX_DAILY_OTP = 10;
//    wrong attempts allowed before otp is permanently purged
    private static final int MAX_FAILED_ATTEMPTS = 3;


//    cryptographically secure random number generator to prevent predictable OTP guessing
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private StringRedisTemplate redisTemplate;

//    salt used to hash otp
    @Value("${app.security.otp-salt}")
    private String salt;

    public String generateOtp(String target)
    {
        String normalizedTarget = target.trim().toLowerCase(Locale.ROOT);
        String cooldownKey = "otp:cooldown:" + normalizedTarget;
        String dailyKey = "otp:daily:" + normalizedTarget;
        String hashKey = "otp:hash:" + normalizedTarget;
        String attemptsKey = "otp:attempts:" + normalizedTarget;

//        anti-flood check
//        hasKey checks if cooldown is still active in redis for specified target
        if (Boolean.TRUE.equals(redisTemplate.hasKey(cooldownKey)))
        {
            Long expireSeconds = redisTemplate.getExpire(cooldownKey);
            throw new BusinessContextException("Please wait " + (expireSeconds != null ? expireSeconds : 60) + " seconds before requesting a new OTP");
        }

//        daily quota check
//        dailyKey reads how many OTPs were generated today for the current user
        String dailyCountStr = redisTemplate.opsForValue().get(dailyKey);
        int dailyCount = dailyCountStr != null ? Integer.parseInt(dailyCountStr) : 0;
        if(dailyCount >= MAX_DAILY_OTP)
        {
            throw new BusinessContextException("daily OTP quota exceeded, try again tomorrow");
        }

//        produces a random 6-digit number between 100000 and 900000
        String otp = String.valueOf(100000 + RANDOM.nextInt(900000));
        String hashedOtp = hashOtp(normalizedTarget,otp);

//        stores salted hash in redis and automatically deletes after 5 minutes
        redisTemplate.opsForValue().set(hashKey,hashedOtp,OTP_TTL);
//        starts the 60-second re-send lock in redis
        redisTemplate.opsForValue().set(cooldownKey,"active",COOLDOWN_TTL);
//        clears any previous wrong-attemp counters for a fresh start
        redisTemplate.delete(attemptsKey);

//        +1 to the user's daily count
        redisTemplate.opsForValue().increment(dailyKey);
        if(dailyCount == 0)
        {
            redisTemplate.expire(dailyKey, DAILY_QUOTA_TTL);
        }
        log.warn("Secure OTP generated for [{}] (cached in Redis with 5-minute TTL)", normalizedTarget);
        return otp;
    }

    public boolean validateOtp(String target, String otp)
    {
        if (target == null || otp == null)
        {
            return false;
        }

        String normalizedTarget = target.trim().toLowerCase(Locale.ROOT);
        String hashKey = "otp:hash:" + normalizedTarget;
        String attemptsKey = "otp:attempts:" + normalizedTarget;

        String storedHash = redisTemplate.opsForValue().get(hashKey);
        if(storedHash == null)
        {
            return false;
        }

//        automatically increment the failure counter by +1
        Long attempts = redisTemplate.opsForValue().increment(attemptsKey);
        if (attempts != null && attempts == 1)
        {
            redisTemplate.expire(attemptsKey, OTP_TTL);
        }

//        if attacker tries more than specified limit then destroy both keys
        if(attempts != null && attempts > MAX_FAILED_ATTEMPTS)
        {
            redisTemplate.delete(hashKey);
            redisTemplate.delete(attemptsKey);
            throw new BusinessContextException("too many incorrect attempts, please request a new OTP");
        }

//        it hashes user entered otp
        String computedHash = hashOtp(normalizedTarget, otp.trim());

//        constant-time comparison to prevent timing attacks
        boolean matches = MessageDigest.isEqual(
                storedHash.getBytes(StandardCharsets.UTF_8),
                computedHash.getBytes(StandardCharsets.UTF_8)
        );

        if(matches)
        {
            redisTemplate.delete(hashKey);
            redisTemplate.delete(attemptsKey);
            return true;
        }
        log.error("Invalid OTP supplied for target [{}]. Attempt: {}/{}", normalizedTarget, attempts, MAX_FAILED_ATTEMPTS);
        return false;
    }


//    this method is use to hash the otp
    private String hashOtp(String target, String otp)
    {
        try
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String combined = otp + ":" + target + ":" + salt;
            byte[] hashBytes = digest.digest(combined.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for(byte b : hashBytes)
            {
                builder.append(String.format("%02x",b));
            }
            return builder.toString();
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new RuntimeException("SHA-256 algorithm not available", e);
        }
    }
}
