package com.example.aiservice.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Document(collection = "documents")
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class Doc
{
    @Id
    private String id;
    private String originalName;
    private long size;
    private String filePath;
    private String contentType;
    private DocStatus docStatus;
    @CreatedDate
    private LocalDateTime createdAt;
}
