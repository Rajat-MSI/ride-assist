package com.example.userservice.dto;

import com.example.userservice.model.UserRole;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class UserResponse
{
    private String id;
    private String firstName;
    private String lastName;
    private String phone;
    private String email;
    private Set<UserRole> role;
}
