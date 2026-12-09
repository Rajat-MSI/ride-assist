package com.example.userservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.userservice.model.OtpPurpose;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Collections;
import java.util.Locale;

@Slf4j
@Service
public class OtpService
{
    // time for OTP to remain valid in redis before auto-expiring
    private static final Duration OTP_TTL = Duration.ofMinutes(5);
    // time for user to wait before requesting another OTP
    private static final Duration COOLDOWN_TTL = Duration.ofSeconds(120);
    // sliding window for counting daily OTP requests within specified time-interval
    private static final Duration DAILY_QUOTA_TTL = Duration.ofHours(24);
    // max OTPs a single phone/email can request per day
    private static final int MAX_DAILY_OTP = 10;
    // wrong attempts allowed before otp is permanently purged
    private static final int MAX_FAILED_ATTEMPTS = 3;

    private static final DefaultRedisScript<Long> INCREMENT_DAILY_QUOTA_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('GET', KEYS[1])\n" +
            "if current and tonumber(current) >= tonumber(ARGV[1]) then\n" +
            "    return -1\n" +
            "end\n" +
            "local updated = redis.call('INCR', KEYS[1])\n" +
            "if redis.call('TTL', KEYS[1]) < 0 then\n" +
            "    redis.call('EXPIRE', KEYS[1], tonumber(ARGV[2]))\n" +
            "end\n" +
            "return updated",
            Long.class
    );

    private static final DefaultRedisScript<Long> DECREMENT_DAILY_QUOTA_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('GET', KEYS[1])\n" +
            "if not current then\n" +
            "    return 0\n" +
            "end\n" +
            "local num = tonumber(current)\n" +
            "if num <= 1 then\n" +
            "    redis.call('DEL', KEYS[1])\n" +
            "    return 0\n" +
            "end\n" +
            "return redis.call('DECR', KEYS[1])",
            Long.class
    );

    private static final DefaultRedisScript<Long> INCREMENT_ATTEMPTS_SCRIPT = new DefaultRedisScript<>(
            "local attempts = redis.call('INCR', KEYS[1])\n" +
            "if redis.call('TTL', KEYS[1]) < 0 then\n" +
            "    redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))\n" +
            "end\n" +
            "return attempts",
            Long.class
    );

    // cryptographically secure random number generator to prevent predictable OTP guessing
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private StringRedisTemplate redisTemplate;

    // salt used to hash otp
    @Value("${app.security.otp-salt}")
    private String salt;

    public String generateOtp(String target, OtpPurpose purpose)
    {
        if (target == null || target.trim().isEmpty())
        {
            throw new BusinessContextException("target is required");
        }
        if (purpose == null)
        {
            throw new BusinessContextException("OTP purpose is required");
        }
        String normalizedTarget = target.trim().toLowerCase(Locale.ROOT);
        String prefix = purpose.getKeyPrefix();
        String cooldownKey = buildKey("cooldown", prefix, normalizedTarget);
        String dailyKey = buildKey("daily", prefix, normalizedTarget);
        String hashKey = buildKey("hash", prefix, normalizedTarget);
        String attemptsKey = buildKey("attempts", prefix, normalizedTarget);

        // atomic anti-flood lock acquisition
        Boolean cooldownAcquired = redisTemplate.opsForValue().setIfAbsent(cooldownKey, "active", COOLDOWN_TTL);
        if (!Boolean.TRUE.equals(cooldownAcquired))
        {
            Long expireSeconds = redisTemplate.getExpire(cooldownKey);
            long waitSeconds = (expireSeconds != null && expireSeconds > 0) ? expireSeconds : 1L;
            throw new BusinessContextException("Please wait " + waitSeconds + " seconds before requesting a new OTP");
        }

        // atomic daily quota check, increment, and TTL enforcement
        Long updatedDailyCount = redisTemplate.execute(
                INCREMENT_DAILY_QUOTA_SCRIPT,
                Collections.singletonList(dailyKey),
                String.valueOf(MAX_DAILY_OTP),
                String.valueOf(DAILY_QUOTA_TTL.toSeconds())
        );
        if (updatedDailyCount == null || updatedDailyCount < 0)
        {
            redisTemplate.delete(cooldownKey);
            throw new BusinessContextException("daily OTP quota exceeded, try again tomorrow");
        }

        // produces a random 6-digit number between 100000 and 999999
        String otp = String.valueOf(100000 + RANDOM.nextInt(900000));
        String hashedOtp = hashOtp(purpose, normalizedTarget, otp);

        // stores salted hash in redis and automatically deletes after 5 minutes
        redisTemplate.opsForValue().set(hashKey, hashedOtp, OTP_TTL);
        // clears any previous wrong-attempt counters for a fresh start
        redisTemplate.delete(attemptsKey);

        log.warn("Secure [{}] OTP generated for [{}] (cached in Redis with 5-minute TTL)", prefix, normalizedTarget);
        return otp;
    }

    public void rollbackOtp(String target, OtpPurpose purpose)
    {
        if (target == null || target.trim().isEmpty() || purpose == null)
        {
            return;
        }
        String normalizedTarget = target.trim().toLowerCase(Locale.ROOT);
        String prefix = purpose.getKeyPrefix();
        redisTemplate.delete(buildKey("hash", prefix, normalizedTarget));
        redisTemplate.delete(buildKey("cooldown", prefix, normalizedTarget));
        redisTemplate.delete(buildKey("attempts", prefix, normalizedTarget));
        redisTemplate.execute(
                DECREMENT_DAILY_QUOTA_SCRIPT,
                Collections.singletonList(buildKey("daily", prefix, normalizedTarget))
        );
    }

    public boolean validateOtp(String target, String otp, OtpPurpose purpose)
    {
        if (target == null || target.trim().isEmpty() || otp == null || otp.trim().isEmpty() || purpose == null)
        {
            return false;
        }

        String normalizedTarget = target.trim().toLowerCase(Locale.ROOT);
        String prefix = purpose.getKeyPrefix();
        String hashKey = buildKey("hash", prefix, normalizedTarget);
        String attemptsKey = buildKey("attempts", prefix, normalizedTarget);

        String storedHash = redisTemplate.opsForValue().get(hashKey);
        if (storedHash == null)
        {
            return false;
        }

        int currentAttempts = getCurrentAttempts(attemptsKey);
        if (currentAttempts >= MAX_FAILED_ATTEMPTS)
        {
            redisTemplate.delete(hashKey);
            redisTemplate.delete(attemptsKey);
            throw new BusinessContextException("too many incorrect attempts, please request a new OTP");
        }

        // hash user entered otp
        String computedHash = hashOtp(purpose, normalizedTarget, otp.trim());

        // constant-time comparison to prevent timing attacks
        boolean matches = MessageDigest.isEqual(
                storedHash.getBytes(StandardCharsets.UTF_8),
                computedHash.getBytes(StandardCharsets.UTF_8)
        );

        if (matches)
        {
            redisTemplate.delete(hashKey);
            redisTemplate.delete(attemptsKey);
            return true;
        }

        // increment failure counter only on mismatch
        Long attempts = redisTemplate.execute(
                INCREMENT_ATTEMPTS_SCRIPT,
                Collections.singletonList(attemptsKey),
                String.valueOf(OTP_TTL.toSeconds())
        );
        log.error("Invalid [{}] OTP supplied for target [{}]. Attempt: {}/{}", prefix, normalizedTarget, attempts, MAX_FAILED_ATTEMPTS);
        return false;
    }

    private String buildKey(String keyType, String purposePrefix, String normalizedTarget)
    {
        return "otp:" + keyType + ":" + purposePrefix + ":" + normalizedTarget;
    }

    private int getCurrentAttempts(String attemptsKey)
    {
        String attemptsStr = redisTemplate.opsForValue().get(attemptsKey);
        if (attemptsStr == null || attemptsStr.isBlank())
        {
            return 0;
        }
        try
        {
            return Integer.parseInt(attemptsStr);
        }
        catch (NumberFormatException e)
        {
            return 0;
        }
    }

    // this method is used to hash the otp
    private String hashOtp(OtpPurpose purpose, String target, String otp)
    {
        try
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String combined = otp + ":" + purpose.getKeyPrefix() + ":" + target + ":" + salt;
            byte[] hashBytes = digest.digest(combined.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (byte b : hashBytes)
            {
                builder.append(String.format("%02x", b));
            }
            return builder.toString();
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new RuntimeException("SHA-256 algorithm not available", e);
        }
    }
}
