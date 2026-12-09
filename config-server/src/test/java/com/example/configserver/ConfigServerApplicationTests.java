package com.example.configserver;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.config.environment.Environment;
import org.springframework.cloud.config.server.environment.EnvironmentRepository;

import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ConfigServerApplicationTests
{
    @Autowired
    private EnvironmentRepository environmentRepository;

    @Test
    void contextLoads()
    {
        assertNotNull(environmentRepository);
    }

    @Test
    void notificationAndAiConfigsResolveCleanlyWithPlaceholdersPreserved()
    {
        Environment notifEnv = environmentRepository.findOne("notification-service", "default", null);
        Map<String, Object> notifProps = notifEnv.getPropertySources().stream()
                .flatMap(ps -> ((Map<?, ?>) ps.getSource()).entrySet().stream())
                .collect(Collectors.toMap(e -> String.valueOf(e.getKey()), Map.Entry::getValue, (a, b) -> a));

        assertEquals("notification-service", notifProps.get("spring.application.name"));
        assertEquals(
                "org.springframework.kafka.support.serializer.JacksonJsonDeserializer",
                notifProps.get("spring.kafka.consumer.properties.spring.deserializer.value.delegate.class"));
        assertEquals(
                "sendOtpEvent:com.example.notificationservice.event.SendOtpEvent",
                notifProps.get("spring.kafka.consumer.properties.spring.json.type.mapping"));

        Environment aiEnv = environmentRepository.findOne("ai-service", "default", null);
        Map<String, Object> aiProps = aiEnv.getPropertySources().stream()
                .flatMap(ps -> ((Map<?, ?>) ps.getSource()).entrySet().stream())
                .collect(Collectors.toMap(e -> String.valueOf(e.getKey()), Map.Entry::getValue, (a, b) -> a));

        assertEquals("${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}", aiProps.get("spring.kafka.bootstrap-servers"));
        assertEquals("${OLLAMA_BASE_URL:http://localhost:11434}", aiProps.get("spring.ai.ollama.base-url"));
        assertEquals("llama3.2:3b", aiProps.get("spring.ai.ollama.chat.model"));
    }
}
