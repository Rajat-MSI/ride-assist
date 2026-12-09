package com.example.userservice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@AllArgsConstructor
@Data
@NoArgsConstructor
@Builder
public class BikeRequest
{
    @NotBlank(message = "brand is required")
    private String brand;
    @NotBlank(message = "model is required")
    private String model;
}
