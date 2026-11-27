package com.example.aiservice.service;

import com.example.aiservice.components.BikeClientComponent;
import com.example.aiservice.components.RagAdvisorComponent;
import com.example.aiservice.dto.BikeDto;
import com.example.aiservice.dto.CitationDto;
import com.example.aiservice.dto.ChatMessageDto;
import com.example.aiservice.dto.UserChatRequest;
import com.example.aiservice.dto.UserChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
public class ChatService {

    @Autowired
    private ChatClient chatClient;

    @Autowired
    private ChatMemory chatMemory;

    @Autowired
    private RagAdvisorComponent ragAdvisorComponent;

    @Autowired
    private BikeClientComponent bikeClientComponent;

    @Autowired
    @Qualifier("clarificationPromptTemplate")
    private PromptTemplate clarificationPromptTemplate;

    public UserChatResponse chat(String userEmail, UserChatRequest userChatRequest)
    {

        String conversationId = (userChatRequest.getConversationId() != null &&
                !userChatRequest.getConversationId().isBlank()) ?
                userChatRequest.getConversationId().trim() : UUID.randomUUID().toString();

        String bikeBrand = userChatRequest.getBrand();
        String bikeModel = userChatRequest.getModel();

        String conversationKey = buildConversationKey(userEmail, conversationId);
        BikeDto bike = bikeClientComponent.resolveActiveBike(userEmail, bikeBrand, bikeModel);

        if(bike == null)
        {
            log.info("no bike context found for user [{}], asking for clarification", userEmail);

            String promptContent = clarificationPromptTemplate.render(Map.of(
                    "query", userChatRequest.getMessage()
            ));

            String clarificationResponse = chatClient.prompt()
                    .user(promptContent)
                    .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey))
                    .call()
                    .content();

            return UserChatResponse.builder()
                    .conversationId(conversationId)
                    .response(clarificationResponse)
                    .brand(null)
                    .model(null)
                    .citations(Collections.emptyList())
                    .build();
        }

        String brand = bike.getBrand();
        String model = bike.getModel();
        RetrievalAugmentationAdvisor rag = ragAdvisorComponent.ragAdvisor(brand, model);

        ChatClientResponse clientResponse = chatClient.prompt()
                .user(userChatRequest.getMessage())
                .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey)
                        .advisors(rag))
                .call()
                .chatClientResponse();

        String modelResponse = "";
        if(clientResponse.chatResponse() != null && clientResponse.chatResponse().getResult() != null)
        {
            modelResponse = clientResponse.chatResponse().getResult().getOutput().getText();
        }
        List<CitationDto> citations = extractCitations(clientResponse);
        return UserChatResponse.builder()
                .conversationId(conversationId)
                .response(modelResponse)
                .citations(citations)
                .brand(brand)
                .model(model)
                .build();
    }

    // reactive streaming chat
    public Flux<String> streamChat(String userEmail, UserChatRequest userChatRequest)
    {
        String conversationId = (userChatRequest.getConversationId() != null &&
                !userChatRequest.getConversationId().isBlank()) ?
                userChatRequest.getConversationId().trim() : UUID.randomUUID().toString();

        String bikeBrand = userChatRequest.getBrand();
        String bikeModel = userChatRequest.getModel();

        String conversationKey = buildConversationKey(userEmail, conversationId);
        BikeDto bike = bikeClientComponent.resolveActiveBike(userEmail, bikeBrand, bikeModel);

        if(bike == null)
        {
            log.info("(streaming response) no bike context found for user [{}], asking for clarification", userEmail);

            return chatClient.prompt()
                    .user(clarificationPromptTemplate.render(Map.of(
                            "query", userChatRequest.getMessage()
                    )))
                    .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey))
                    .stream()
                    .content();
        }

        String brand = bike.getBrand();
        String model = bike.getModel();
        RetrievalAugmentationAdvisor rag = ragAdvisorComponent.ragAdvisor(brand, model);
        log.info("Executing RAG stream chat for user [{}] with motorcycle [{} {}]", userEmail, brand, model);

        return chatClient.prompt()
                .user(userChatRequest.getMessage())
                .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey)
                        .advisors(rag))
                .stream()
                .content();
    }

    // fetches historical messages from chatmemory for a given conversation
    public List<ChatMessageDto> getChatHistory(String userEmail, String conversationId)
    {
        if(userEmail == null || userEmail.isBlank() || conversationId == null || conversationId.isBlank())
        {
            return Collections.emptyList();
        }
        String conversationKey = buildConversationKey(userEmail, conversationId);
        List<Message> messages = chatMemory.get(conversationKey);
        if(messages.isEmpty())
        {
            return Collections.emptyList();
        }

        return messages.stream()
                .map(m -> {
                    m.getMessageType();
                    return ChatMessageDto.builder()
                            .messageType(m.getMessageType().name())
                            .content(m.getText())
                            .build();
                })
                .toList();
    }

    public void clearChatHistory(String userEmail, String conversationId)
    {
        if(userEmail == null || userEmail.isBlank()|| conversationId == null || conversationId.isBlank())
        {
            return;
        }
        String conversationKey = buildConversationKey(userEmail, conversationId);
        chatMemory.clear(conversationKey);
        log.warn("cleared chat memory for key [{}]", conversationKey);
    }

    private String buildConversationKey(String userEmail, String conversationId)
    {
        String emailPrefix = (userEmail != null && !userEmail.isBlank()) ? userEmail.trim().toLowerCase() : "anonymous";
        return emailPrefix + ":" + conversationId.trim();
    }

    // extract and de duplicate citations using Spring AI DOCUMENT_CONTEXT
    private List<CitationDto> extractCitations(ChatClientResponse clientResponse)
    {
        if (clientResponse == null)
        {
            return Collections.emptyList();
        }

        Object docs;
        docs = clientResponse.context().get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT);
        if (docs == null && clientResponse.chatResponse() != null)
        {
            docs = clientResponse.chatResponse().getMetadata().get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT);
        }

        if (!(docs instanceof List<?> list) || list.isEmpty())
        {
            return Collections.emptyList();
        }

        Map<String, CitationDto> uniqueCitations = new LinkedHashMap<>();
        for(Object item : list)
        {
            if(item instanceof Document document)
            {
                String sourceFile = (String) document.getMetadata().getOrDefault("source","manual.pdf");
                int pageNumber = 0;
                Object pageObj = document.getMetadata().get("page-number");
                if(pageObj instanceof Number num)
                {
                    pageNumber = num.intValue();
                }
                else if (pageObj instanceof String str)
                {
                    try
                    {
                        pageNumber = Integer.parseInt(str);
                    }
                    catch (NumberFormatException ignored)
                    {
                    }
                }

                Double score = document.getScore();
                double relevanceScore = (score != null) ? score : 0.0;
                String key = sourceFile + ":" + pageNumber;

                uniqueCitations.merge(key, CitationDto.builder()
                        .sourceFile(sourceFile)
                        .pageNumber(pageNumber)
                        .relevanceScore(relevanceScore)
                        .build(), (existing, replacement) -> replacement.getRelevanceScore() > existing.getRelevanceScore() ? replacement : existing);
            }
        }
        return new ArrayList<>(uniqueCitations.values());
    }
}
