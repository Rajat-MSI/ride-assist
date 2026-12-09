package com.example.notificationservice.config;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Slf4j
@Configuration
public class KafkaErrorHandlingConfig
{
    @Bean
    public CommonErrorHandler kafkaErrorHandler(
            @Autowired(required = false) KafkaTemplate<Object, Object> kafkaTemplate)
    {
        ConsumerRecordRecoverer recoverer = kafkaTemplate != null
                ? new DeadLetterPublishingRecoverer(kafkaTemplate)
                : (record, ex) -> log.error(
                        "Kafka record exhausted retries and no KafkaTemplate available for DLT. Topic={}, Partition={}, Offset={}",
                        record.topic(), record.partition(), record.offset(), ex);

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 2L));
        errorHandler.addNotRetryableExceptions(
                BusinessContextException.class,
                IllegalArgumentException.class
        );
        return errorHandler;
    }
}
