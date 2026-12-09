package com.example.userservice.model;

public enum OtpPurpose
{
    LOGIN("login"),
    RECOVERY("recover");

    private final String keyPrefix;

    OtpPurpose(String keyPrefix)
    {
        this.keyPrefix = keyPrefix;
    }

    public String getKeyPrefix()
    {
        return keyPrefix;
    }
}
