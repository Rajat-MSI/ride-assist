package com.example.aiservice.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig
{
    public static final String DOCUMENT_UPLOADED_TOPIC = "document-uploaded-topic";
    public static final String DOCUMENT_EXTRACTED_TOPIC = "document-extracted-topic";

    @Value("${app.kafka.topic.partitions:3}")
    private int partitions;

    @Value("${app.kafka.topic.replicas:1}")
    private int replicas;


    @Bean
    public NewTopic documentUploadedTopic()
    {
        return TopicBuilder.name(DOCUMENT_UPLOADED_TOPIC)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }

    @Bean
    public NewTopic documentExtractedTopic()
    {
        return TopicBuilder.name(DOCUMENT_EXTRACTED_TOPIC)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }
}
