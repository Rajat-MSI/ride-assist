package com.example.aiservice.config;

import io.netty.channel.ChannelOption;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.Resource;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;

@Configuration
@Slf4j
public class ModelConfig
{
    private static ReactorClientHttpConnector createOllamaTimeoutConnector()
    {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
                .responseTimeout(Duration.ofMinutes(10));
        return new ReactorClientHttpConnector(httpClient);
    }

    @Bean
    @Primary
    public WebClient.Builder webClientBuilder()
    {
        return WebClient.builder().clientConnector(createOllamaTimeoutConnector());
    }

    @Bean("loadBalancedWebClientBuilder")
    @LoadBalanced
    public WebClient.Builder loadBalancedWebClientBuilder()
    {
        return WebClient.builder();
    }

    @Bean("orderedChatMemoryRepository")
    @Primary
    public ChatMemoryRepository orderedChatMemoryRepository(MongoTemplate mongoTemplate)
    {
        return new OrderedMongoChatMemoryRepository(mongoTemplate);
    }

    @Bean
    @Primary
    public ChatMemory chatMemory(
            ChatMemoryRepository chatMemoryRepository,
            @Value("${app.chat.memory.max-messages:5}") int maxMessages)
    {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(chatMemoryRepository)
                .maxMessages(Math.max(1, maxMessages))
                .build();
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
    public PromptTemplate conversationalPromptTemplate(
            @Value("classpath:/prompts/conversational-prompt.st") Resource resource )
    {
        return new PromptTemplate(resource);
    }

    @Bean
    public OllamaChatOptions defaultOllamaChatOptions(
            @Value("${spring.ai.ollama.chat.model:llama3.2:3b}") String model,
            @Value("${spring.ai.ollama.chat.temperature:0.3}") Double temperature,
            @Value("${app.ollama.num-ctx:3072}") Integer numCtx,
            @Value("${app.ollama.max-tokens:4096}") Integer maxTokens,
            @Value("${app.ollama.top-p:0.95}") Double topP,
            @Value("${app.ollama.top-k:20}") Integer topK,
            @Value("${app.ollama.repeat-penalty:1.05}") Double repeatPenalty,
            @Value("${app.ollama.num-gpu:#{null}}") Integer numGpu,
            @Value("${app.ollama.main-gpu:#{null}}") Integer mainGpu)
    {
        OllamaChatOptions.Builder builder = OllamaChatOptions.builder()
                .model(model)
                .temperature(temperature)
                .numCtx(numCtx)
                .topP(topP)
                .topK(topK)
                .repeatPenalty(repeatPenalty)
                .maxTokens(maxTokens);

        if (numGpu != null)
        {
            builder.numGPU(numGpu);
        }
        if (mainGpu != null)
        {
            builder.mainGPU(mainGpu);
        }
        return builder.build();
    }

    @Bean
    public ChatClient chatClient(
            ChatClient.Builder chatClientBuilder,
            ChatMemory chatMemory,
            OllamaChatOptions defaultOllamaChatOptions)
    {
        return chatClientBuilder
                .defaultAdvisors(new SimpleLoggerAdvisor(),
                        MessageChatMemoryAdvisor.builder(chatMemory).build())
                .defaultOptions(defaultOllamaChatOptions.mutate())
                .build();
    }

    @Bean
    public TokenTextSplitter tokenTextSplitter(
            @Value("${app.ingestion.chunk-size:500}") int chunkSize)
    {
        return TokenTextSplitter.builder()
                .withChunkSize(chunkSize)
                .withMinChunkSizeChars(150)
                .withMinChunkLengthToEmbed(5)
                .withMaxNumChunks(10000)
                .withKeepSeparator(true)
                .build();
    }
}
