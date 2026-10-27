package com.example.aiservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class AsyncConfig
{
    // For processing multiple PDF files concurrently
    @Bean(name = "fileExecutor")
    public Executor fileExecutor()
    {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("file-worker");
        executor.initialize();
        return executor;
    }

    // For processing individual pages of a PDF concurrently
    @Bean(name = "pageExecutor")
    public Executor pageExecutor()
    {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("page-worker");
        executor.initialize();
        return executor;
    }
}
