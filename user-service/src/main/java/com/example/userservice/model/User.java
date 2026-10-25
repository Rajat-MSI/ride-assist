package com.example.userservice.model;

import com.example.userservice.dto.BikeRequest;
import com.example.userservice.dto.UserRequest;
import lombok.Builder;
import lombok.Data;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Document(collection = "users")
@Builder
public class User
{
    @Id
    private String id;
    private String keyCloakId;
    private String firstname;
    private String lastname;
    private String password;
    @Indexed(unique = true)
    private String phone;
    private UserRole role;
    @CreatedDate
    private LocalDateTime createdAt;
    @LastModifiedBy
    private LocalDateTime updatedAt;
}
