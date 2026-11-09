package com.example.aiservice.event;

public record DocumentExtractedEvent(
        String docId,
        String originalName,
        String sourceFilePath,
        String extractedPayloadPath,
        String brand,
        String model,
        int pageCount
) {}
