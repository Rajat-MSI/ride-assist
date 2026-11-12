package com.example.userservice.model;

import lombok.Builder;
import lombok.Data;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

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
    @Indexed(unique = true)
    private String phone;
    @Indexed(unique = true, sparse = true)
    private String email;
    private UserRole role;
    @CreatedDate
    private LocalDateTime createdAt;
    @LastModifiedBy
    private LocalDateTime updatedAt;
}
