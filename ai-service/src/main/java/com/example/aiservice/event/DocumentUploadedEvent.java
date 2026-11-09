package com.example.aiservice.event;

public record DocumentUploadedEvent(
        String docId,
        String originalName,
        String filePath,
        String brand,
        String model,
        long size,
        String contentType
) {}
