package com.example.aiservice.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig
{
    public static final String DOCUMENT_UPLOADED_TOPIC = "document-uploaded-topic";
    public static final String DOCUMENT_EXTRACTED_TOPIC = "document-extracted-topic";

    @Bean
    public NewTopic documentUploadedTopic()
    {
        return TopicBuilder.name(DOCUMENT_UPLOADED_TOPIC)
                .partitions(6)
                .replicas(2)
                .build();
    }

    @Bean
    public NewTopic documentExtractedTopic()
    {
        return TopicBuilder.name(DOCUMENT_EXTRACTED_TOPIC)
                .partitions(6)
                .replicas(2)
                .build();
    }
}
