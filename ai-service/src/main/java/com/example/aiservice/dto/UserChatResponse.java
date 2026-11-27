package com.example.aiservice.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@AllArgsConstructor
@Builder
@NoArgsConstructor
public class UserChatResponse
{
    private String conversationId;
    private String response;
    private String brand;
    private String model;
    private List<CitationDto> citations;
}
