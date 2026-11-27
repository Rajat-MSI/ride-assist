package com.example.aiservice.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
@Slf4j
public class ModelConfig
{
    @Bean
    @LoadBalanced
    public WebClient.Builder webClientBuilder()
    {
        return WebClient.builder();
    }

    @Bean
    public PromptTemplate queryRewritePromptTemplate(
            @Value("classpath:/prompts/query-rewrite.st") Resource resource )
    {
        return new PromptTemplate(resource);
    }

    @Bean
    public PromptTemplate ragSystemPromptTemplate(
            @Value("classpath:/prompts/rag-system.st") Resource resource )
    {
        return new PromptTemplate(resource);
    }

    @Bean
    public PromptTemplate clarificationPromptTemplate(
            @Value("classpath:/prompts/clarification-prompt.st") Resource resource )
    {
        return new PromptTemplate(resource);
    }

    @Bean
    public PromptTemplate emptyContextPrompt(
            @Value("classpath:/prompts/empty-context-prompt.st") Resource resource )
    {
        return new PromptTemplate(resource);
    }

    @Bean
    public ChatClient chatClient(ChatClient.Builder chatClientBuilder, ChatMemory chatMemory)
    {
        return chatClientBuilder
                .defaultAdvisors(new SimpleLoggerAdvisor(),
                        MessageChatMemoryAdvisor.builder(chatMemory).build())
                .defaultOptions(OllamaChatOptions.builder()
                        .model("llama3.2:3b")
                        .numGPU(99)
                        .mainGPU(1)
                        .temperature(0.3)
                        .maxTokens(300)
                        .thinkLow()
                )
                .build();
    }

    @Bean
    public TokenTextSplitter tokenTextSplitter()
    {
        return TokenTextSplitter.builder()
                .withChunkSize(1000)
                .withMinChunkSizeChars(200)
                .withMinChunkLengthToEmbed(5)
                .withMaxNumChunks(10000)
                .withKeepSeparator(true)
                .build();
    }
}
