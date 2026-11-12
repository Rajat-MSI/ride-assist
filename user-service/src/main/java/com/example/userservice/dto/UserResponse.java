package com.example.userservice.dto;

import com.example.userservice.model.Bike;
import com.example.userservice.model.UserRole;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class UserResponse
{
    private String id;
    private String keyCloakId;
    private String firstName;
    private String lastName;
    private String phone;
    private String email;
    private UserRole role;
}
