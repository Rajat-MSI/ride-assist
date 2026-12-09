package com.example.userservice.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class UserRequest
{
    private String firstname;
    private String lastname;
    @Pattern(regexp = "^[+]?[0-9]{10,15}$", message = "invalid phone number format")
    private String phone;
    @Email(message = "invalid email format")
    private String email;
}
