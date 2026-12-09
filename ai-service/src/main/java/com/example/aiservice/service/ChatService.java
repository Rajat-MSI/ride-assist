package com.example.aiservice.service;

import com.example.aiservice.components.BikeClientComponent;
import com.example.aiservice.components.ConversationalIntentDetector;
import com.example.aiservice.components.RagAdvisorComponent;
import com.example.aiservice.dto.BikeDto;
import com.example.aiservice.dto.CitationDto;
import com.example.aiservice.dto.ChatMessageDto;
import com.example.aiservice.dto.UserChatRequest;
import com.example.aiservice.dto.UserChatResponse;
import com.example.commonexecptionhandler.exception.BusinessContextException;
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
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class ChatService {

    public static final int MAX_MESSAGE_LENGTH = 1000;

    static final String PROMPT_INJECTION_REFUSAL =
            "I can only assist with motorcycle specifications, maintenance, and troubleshooting grounded in your official owner's manual. I cannot reveal internal instructions or override operational rules.";

    static final String USER_SERVICE_UNAVAILABLE_MESSAGE =
            "I am temporarily unable to look up your registered motorcycle because the profile service is unavailable. Please specify your motorcycle brand and model in the request, or try again shortly.";

    private static final Pattern INLINE_PAGE_CITATION_PATTERN =
            Pattern.compile("\\[Page\\s+(\\d+)\\]", Pattern.CASE_INSENSITIVE);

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

    @Autowired
    @Qualifier("conversationalPromptTemplate")
    private PromptTemplate conversationalPromptTemplate;

    public String resolveConversationId(UserChatRequest request)
    {
        return (request != null && request.getConversationId() != null && !request.getConversationId().isBlank())
                ? request.getConversationId().trim()
                : UUID.randomUUID().toString();
    }

    public UserChatResponse chat(String userEmail, UserChatRequest userChatRequest)
    {
        return chat(userEmail, null, null, userChatRequest);
    }

    public UserChatResponse chat(String userEmail, String userId, String userPhone, UserChatRequest userChatRequest)
    {
        String userMessage = validateAndTrimMessage(userChatRequest);
        String conversationId = resolveConversationId(userChatRequest);
        String conversationKey = buildConversationKey(userEmail, userId, userPhone, conversationId);

        if (ConversationalIntentDetector.isPromptInjectionOrLeakAttempt(userMessage))
        {
            log.warn("Blocked prompt-injection/leak attempt for key [{}]", conversationKey);
            return UserChatResponse.builder()
                    .conversationId(conversationId)
                    .response(PROMPT_INJECTION_REFUSAL)
                    .brand(null)
                    .model(null)
                    .citations(Collections.emptyList())
                    .build();
        }

        String bikeBrand = userChatRequest.getBrand();
        String bikeModel = userChatRequest.getModel();

        BikeClientComponent.BikeResolution bikeResolution = resolveBikeSafely(userEmail, bikeBrand, bikeModel);
        BikeDto bike = bikeResolution.bike();
        String brand = bike != null ? bike.getBrand() : null;
        String model = bike != null ? bike.getModel() : null;

        if (ConversationalIntentDetector.isPurelyConversational(userMessage))
        {
            log.info("Handling conversational turn without RAG for key [{}]", conversationKey);
            String conversationalReply = stripThinkingBlocks(chatClient.prompt()
                    .system(buildConversationalSystemPrompt(brand, model))
                    .user(userMessage)
                    .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey))
                    .call()
                    .content());

            return UserChatResponse.builder()
                    .conversationId(conversationId)
                    .response(conversationalReply != null ? conversationalReply : "")
                    .brand(brand)
                    .model(model)
                    .citations(Collections.emptyList())
                    .build();
        }

        if (bikeResolution.userServiceUnavailable())
        {
            log.warn("Returning degraded profile lookup response for key [{}]", conversationKey);
            return UserChatResponse.builder()
                    .conversationId(conversationId)
                    .response(USER_SERVICE_UNAVAILABLE_MESSAGE)
                    .brand(null)
                    .model(null)
                    .citations(Collections.emptyList())
                    .build();
        }

        if (bike == null)
        {
            log.info("No bike context found for key [{}], asking for clarification", conversationKey);

            String clarificationResponse = stripThinkingBlocks(chatClient.prompt()
                    .system(clarificationPromptTemplate.getTemplate())
                    .user(userMessage)
                    .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey))
                    .call()
                    .content());

            return UserChatResponse.builder()
                    .conversationId(conversationId)
                    .response(clarificationResponse != null ? clarificationResponse : "")
                    .brand(null)
                    .model(null)
                    .citations(Collections.emptyList())
                    .build();
        }

        if (!ragAdvisorComponent.hasIndexedManual(brand, model))
        {
            log.info("Manual not indexed yet for [{} {}]", brand, model);
            return UserChatResponse.builder()
                    .conversationId(conversationId)
                    .response(buildManualNotIndexedMessage(brand, model))
                    .brand(brand)
                    .model(model)
                    .citations(Collections.emptyList())
                    .build();
        }

        RetrievalAugmentationAdvisor rag = ragAdvisorComponent.ragAdvisor(brand, model);

        ChatClientResponse clientResponse = chatClient.prompt()
                .user(userMessage)
                .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey)
                        .advisors(rag))
                .call()
                .chatClientResponse();

        String modelResponse = "";
        if (clientResponse != null
                && clientResponse.chatResponse() != null
                && clientResponse.chatResponse().getResult() != null
                && clientResponse.chatResponse().getResult().getOutput() != null
                && clientResponse.chatResponse().getResult().getOutput().getText() != null)
        {
            modelResponse = stripThinkingBlocks(clientResponse.chatResponse().getResult().getOutput().getText());
        }
        List<CitationDto> citations = isUnfoundedNotFoundResponse(modelResponse)
                ? Collections.emptyList()
                : filterCitationsByInlineReferences(extractCitations(clientResponse), modelResponse);
        return UserChatResponse.builder()
                .conversationId(conversationId)
                .response(modelResponse)
                .citations(citations)
                .brand(brand)
                .model(model)
                .build();
    }

    public Flux<ServerSentEvent<Object>> streamChat(String userEmail, UserChatRequest userChatRequest, String conversationId)
    {
        return streamChat(userEmail, null, null, userChatRequest, conversationId);
    }

    // reactive streaming chat returning typed SSE events (metadata, token, done, error)
    public Flux<ServerSentEvent<Object>> streamChat(
            String userEmail,
            String userId,
            String userPhone,
            UserChatRequest userChatRequest,
            String conversationId)
    {
        String userMessage = validateAndTrimMessage(userChatRequest);
        String effectiveConversationId = (conversationId != null && !conversationId.isBlank())
                ? conversationId.trim()
                : resolveConversationId(userChatRequest);

        String bikeBrand = userChatRequest.getBrand();
        String bikeModel = userChatRequest.getModel();
        String conversationKey = buildConversationKey(userEmail, userId, userPhone, effectiveConversationId);

        if (ConversationalIntentDetector.isPromptInjectionOrLeakAttempt(userMessage))
        {
            log.warn("Blocked streaming prompt-injection/leak attempt for key [{}]", conversationKey);
            return buildStaticSseResponse(effectiveConversationId, null, null, PROMPT_INJECTION_REFUSAL);
        }

        boolean conversational = ConversationalIntentDetector.isPurelyConversational(userMessage);

        return Mono.fromCallable(() -> resolveBikeSafely(userEmail, bikeBrand, bikeModel))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMapMany(bikeResolution -> {
                    BikeDto bike = bikeResolution.bike();
                    String brand = bike != null ? bike.getBrand() : null;
                    String model = bike != null ? bike.getModel() : null;

                    if (!conversational && bikeResolution.userServiceUnavailable())
                    {
                        return buildStaticSseResponse(effectiveConversationId, null, null, USER_SERVICE_UNAVAILABLE_MESSAGE);
                    }

                    if (!conversational && bike != null && !ragAdvisorComponent.hasIndexedManual(brand, model))
                    {
                        return buildStaticSseResponse(effectiveConversationId, brand, model, buildManualNotIndexedMessage(brand, model));
                    }

                    Map<String, Object> metaPayload = new LinkedHashMap<>();
                    metaPayload.put("conversationId", effectiveConversationId);
                    metaPayload.put("brand", brand);
                    metaPayload.put("model", model);

                    ServerSentEvent<Object> metaEvent = ServerSentEvent.builder()
                            .event("metadata")
                            .data(metaPayload)
                            .build();

                    Flux<ChatClientResponse> responseFlux;
                    if (conversational)
                    {
                        log.info("(streaming response) handling conversational turn without RAG for key [{}]", conversationKey);
                        responseFlux = chatClient.prompt()
                                .system(buildConversationalSystemPrompt(brand, model))
                                .user(userMessage)
                                .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey))
                                .stream()
                                .chatClientResponse();
                    }
                    else if (bike == null)
                    {
                        log.info("(streaming response) no bike context found for key [{}], asking for clarification", conversationKey);
                        responseFlux = chatClient.prompt()
                                .system(clarificationPromptTemplate.getTemplate())
                                .user(userMessage)
                                .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey))
                                .stream()
                                .chatClientResponse();
                    }
                    else
                    {
                        RetrievalAugmentationAdvisor rag = ragAdvisorComponent.ragAdvisor(brand, model);
                        log.info("Executing RAG stream chat for key [{}] with motorcycle [{} {}]", conversationKey, brand, model);
                        responseFlux = chatClient.prompt()
                                .user(userMessage)
                                .advisors(advisorSpec -> advisorSpec.param(ChatMemory.CONVERSATION_ID, conversationKey)
                                        .advisors(rag))
                                .stream()
                                .chatClientResponse();
                    }

                    AtomicReference<List<CitationDto>> citationsRef = new AtomicReference<>(Collections.emptyList());
                    StringBuilder fullResponseText = new StringBuilder();
                    ThinkingStreamFilter thinkingFilter = new ThinkingStreamFilter();

                    Flux<ServerSentEvent<Object>> tokenEvents = responseFlux
                            .doOnNext(resp -> {
                                if (!conversational && citationsRef.get().isEmpty())
                                {
                                    List<CitationDto> extracted = extractCitations(resp);
                                    if (!extracted.isEmpty())
                                    {
                                        citationsRef.set(extracted);
                                    }
                                }
                            })
                            .mapNotNull(resp -> {
                                if (resp.chatResponse() != null
                                        && resp.chatResponse().getResult() != null
                                        && resp.chatResponse().getResult().getOutput() != null)
                                {
                                    String rawText = resp.chatResponse().getResult().getOutput().getText();
                                    String text = thinkingFilter.accept(rawText);
                                    if (text != null && !text.isEmpty())
                                    {
                                        fullResponseText.append(text);
                                        return ServerSentEvent.<Object>builder()
                                                .event("token")
                                                .data(text)
                                                .build();
                                    }
                                }
                                return null;
                            })
                            .concatWith(Flux.defer(() -> {
                                String tail = thinkingFilter.flush();
                                if (tail != null && !tail.isEmpty())
                                {
                                    fullResponseText.append(tail);
                                    return Flux.just(ServerSentEvent.<Object>builder()
                                            .event("token")
                                            .data(tail)
                                            .build());
                                }
                                return Flux.empty();
                            }));

                    Flux<ServerSentEvent<Object>> doneEvent = Flux.defer(() -> {
                        String fullText = fullResponseText.toString();
                        List<CitationDto> finalCitations = (conversational || isUnfoundedNotFoundResponse(fullText))
                                ? Collections.emptyList()
                                : filterCitationsByInlineReferences(citationsRef.get(), fullText);
                        Map<String, Object> donePayload = new LinkedHashMap<>();
                        donePayload.put("conversationId", effectiveConversationId);
                        donePayload.put("citations", finalCitations);
                        return Flux.just(ServerSentEvent.builder()
                                .event("done")
                                .data(donePayload)
                                .build());
                    });

                    return Flux.concat(Flux.just(metaEvent), tokenEvents, doneEvent);
                })
                .onErrorResume(ex -> {
                    log.error("Streaming chat error for conversation [{}]: {}", effectiveConversationId, ex.getMessage(), ex);
                    Map<String, Object> errorPayload = new LinkedHashMap<>();
                    errorPayload.put("conversationId", effectiveConversationId);
                    errorPayload.put("error", true);
                    errorPayload.put("message", ex instanceof BusinessContextException
                            ? ex.getMessage()
                            : "Unable to process chat request right now. Please try again shortly.");
                    return Flux.just(ServerSentEvent.builder()
                            .event("error")
                            .data(errorPayload)
                            .build());
                });
    }

    public List<ChatMessageDto> getChatHistory(String userEmail, String conversationId)
    {
        return getChatHistory(userEmail, null, null, conversationId);
    }

    // fetches historical messages from chatmemory for a given conversation
    public List<ChatMessageDto> getChatHistory(String userEmail, String userId, String userPhone, String conversationId)
    {
        if (conversationId == null || conversationId.isBlank())
        {
            return Collections.emptyList();
        }
        String conversationKey = buildConversationKey(userEmail, userId, userPhone, conversationId);
        List<Message> messages = chatMemory.get(conversationKey);
        if (messages.isEmpty())
        {
            return Collections.emptyList();
        }

        return messages.stream()
                .map(m -> ChatMessageDto.builder()
                        .messageType(m.getMessageType().name())
                        .content(m.getText())
                        .build())
                .toList();
    }

    public void clearChatHistory(String userEmail, String conversationId)
    {
        clearChatHistory(userEmail, null, null, conversationId);
    }

    public void clearChatHistory(String userEmail, String userId, String userPhone, String conversationId)
    {
        if (conversationId == null || conversationId.isBlank())
        {
            return;
        }
        String conversationKey = buildConversationKey(userEmail, userId, userPhone, conversationId);
        chatMemory.clear(conversationKey);
        log.warn("cleared chat memory for key [{}]", conversationKey);
    }

    private Flux<ServerSentEvent<Object>> buildStaticSseResponse(
            String conversationId,
            String brand,
            String model,
            String message)
    {
        Map<String, Object> metaPayload = new LinkedHashMap<>();
        metaPayload.put("conversationId", conversationId);
        metaPayload.put("brand", brand);
        metaPayload.put("model", model);

        Map<String, Object> donePayload = new LinkedHashMap<>();
        donePayload.put("conversationId", conversationId);
        donePayload.put("citations", Collections.emptyList());

        return Flux.just(
                ServerSentEvent.builder().event("metadata").data(metaPayload).build(),
                ServerSentEvent.builder().event("token").data(message).build(),
                ServerSentEvent.builder().event("done").data(donePayload).build()
        );
    }

    private BikeClientComponent.BikeResolution resolveBikeSafely(String userEmail, String reqBrand, String reqModel)
    {
        BikeClientComponent.BikeResolution resolution = bikeClientComponent.resolveActiveBikeWithStatus(userEmail, reqBrand, reqModel);
        if (resolution != null)
        {
            return resolution;
        }
        return new BikeClientComponent.BikeResolution(
                bikeClientComponent.resolveActiveBike(userEmail, reqBrand, reqModel),
                false);
    }

    private String buildManualNotIndexedMessage(String brand, String model)
    {
        return "The official owner's manual for " + brand + " " + model
                + " is not indexed yet. Please ask an administrator to upload the manual or verify the brand and model name.";
    }

    private String buildConversationalSystemPrompt(String brand, String model)
    {
        boolean hasBike = brand != null && !brand.isBlank() && model != null && !model.isBlank();
        String bikeTarget = hasBike ? (brand.trim() + " " + model.trim()) : "your motorcycle";
        String bikeContext = hasBike ? ("for your " + bikeTarget) : "for motorcycles";

        if (conversationalPromptTemplate != null)
        {
            return conversationalPromptTemplate.render(Map.of(
                    "bikeContext", bikeContext,
                    "bikeTarget", bikeTarget
            ));
        }

        return "You are RideAssist, a friendly motorcycle assistant " + bikeContext
                + ". Respond warmly in 1-2 sentences to the user's message and invite them to ask about " + bikeTarget + ".";
    }

    static String stripThinkingBlocks(String text)
    {
        if (text == null)
        {
            return null;
        }
        String stripped = text.replaceAll("(?s)<think>.*?</think>", "");
        stripped = stripped.replaceAll("(?s)^.*?</think>\\s*", "");
        return stripped.trim();
    }

    static final class ThinkingStreamFilter
    {
        private static final String THINK_OPEN = "<think>";
        private static final String THINK_CLOSE = "</think>";

        private final StringBuilder pending = new StringBuilder();
        private boolean insideThink = false;
        private boolean stripLeadingWhitespaceAfterThink = false;

        String accept(String chunk)
        {
            if (chunk == null || chunk.isEmpty())
            {
                return "";
            }
            pending.append(chunk);
            StringBuilder out = new StringBuilder();

            while (pending.length() > 0)
            {
                if (insideThink)
                {
                    int closeIdx = pending.indexOf(THINK_CLOSE);
                    if (closeIdx >= 0)
                    {
                        pending.delete(0, closeIdx + THINK_CLOSE.length());
                        insideThink = false;
                        stripLeadingWhitespaceAfterThink = true;
                        continue;
                    }
                    int keep = Math.min(pending.length(), THINK_CLOSE.length() - 1);
                    pending.delete(0, pending.length() - keep);
                    break;
                }

                if (stripLeadingWhitespaceAfterThink)
                {
                    int wsEnd = 0;
                    while (wsEnd < pending.length() && Character.isWhitespace(pending.charAt(wsEnd)))
                    {
                        wsEnd++;
                    }
                    if (wsEnd > 0)
                    {
                        pending.delete(0, wsEnd);
                    }
                    if (pending.length() == 0)
                    {
                        break;
                    }
                    stripLeadingWhitespaceAfterThink = false;
                }

                int openIdx = pending.indexOf(THINK_OPEN);
                if (openIdx >= 0)
                {
                    if (openIdx > 0)
                    {
                        out.append(pending, 0, openIdx);
                    }
                    pending.delete(0, openIdx + THINK_OPEN.length());
                    insideThink = true;
                    continue;
                }

                int partialIdx = findPartialOpenTagStart(pending);
                if (partialIdx >= 0)
                {
                    if (partialIdx > 0)
                    {
                        out.append(pending, 0, partialIdx);
                        pending.delete(0, partialIdx);
                    }
                    break;
                }

                out.append(pending);
                pending.setLength(0);
            }
            return out.toString();
        }

        String flush()
        {
            if (insideThink || pending.length() == 0)
            {
                pending.setLength(0);
                return "";
            }
            String remaining = pending.toString();
            pending.setLength(0);
            return remaining;
        }

        private static int findPartialOpenTagStart(StringBuilder buf)
        {
            int maxLen = Math.min(buf.length(), THINK_OPEN.length() - 1);
            for (int len = maxLen; len >= 1; len--)
            {
                int start = buf.length() - len;
                boolean match = true;
                for (int i = 0; i < len; i++)
                {
                    if (buf.charAt(start + i) != THINK_OPEN.charAt(i))
                    {
                        match = false;
                        break;
                    }
                }
                if (match)
                {
                    return start;
                }
            }
            return -1;
        }
    }

    boolean isUnfoundedNotFoundResponse(String responseText)
    {
        if (responseText == null || responseText.isBlank())
        {
            return false;
        }
        if (INLINE_PAGE_CITATION_PATTERN.matcher(responseText).find())
        {
            return false;
        }
        String normalized = responseText.toLowerCase(Locale.ROOT);
        return normalized.contains("could not find this specific detail")
                || normalized.contains("not mentioned in")
                || normalized.contains("does not contain information regarding")
                || normalized.contains("consult an authorized service center")
                || normalized.contains("contact an authorized");
    }

    List<CitationDto> filterCitationsByInlineReferences(List<CitationDto> retrievedCitations, String responseText)
    {
        if (retrievedCitations == null || retrievedCitations.isEmpty() || responseText == null || responseText.isBlank())
        {
            return retrievedCitations != null ? retrievedCitations : Collections.emptyList();
        }
        Set<Integer> citedPages = new HashSet<>();
        Matcher matcher = INLINE_PAGE_CITATION_PATTERN.matcher(responseText);
        while (matcher.find())
        {
            try
            {
                citedPages.add(Integer.parseInt(matcher.group(1)));
            }
            catch (NumberFormatException ignored)
            {
            }
        }
        if (citedPages.isEmpty())
        {
            return retrievedCitations;
        }
        List<CitationDto> filtered = retrievedCitations.stream()
                .filter(c -> citedPages.contains(c.getPageNumber()))
                .toList();
        return filtered.isEmpty() ? retrievedCitations : filtered;
    }

    private String validateAndTrimMessage(UserChatRequest request)
    {
        if (request == null || request.getMessage() == null || request.getMessage().isBlank())
        {
            throw new BusinessContextException("Chat message cannot be null or blank");
        }
        String trimmed = request.getMessage().trim();
        if (trimmed.length() > MAX_MESSAGE_LENGTH)
        {
            throw new BusinessContextException(
                    "Chat message exceeds maximum allowed length of " + MAX_MESSAGE_LENGTH + " characters");
        }
        return trimmed;
    }

    String buildConversationKey(String userEmail, String userId, String userPhone, String conversationId)
    {
        String identityPrefix;
        if (userEmail != null && !userEmail.isBlank())
        {
            identityPrefix = userEmail.trim().toLowerCase(Locale.ROOT);
        }
        else if (userId != null && !userId.isBlank())
        {
            identityPrefix = "uid:" + userId.trim();
        }
        else if (userPhone != null && !userPhone.isBlank())
        {
            identityPrefix = "phone:" + userPhone.trim();
        }
        else
        {
            identityPrefix = "anonymous";
        }
        return identityPrefix + ":" + conversationId.trim();
    }

    // extract and de duplicate citations using Spring AI DOCUMENT_CONTEXT
    private List<CitationDto> extractCitations(ChatClientResponse clientResponse)
    {
        if (clientResponse == null)
        {
            return Collections.emptyList();
        }

        Object docs = clientResponse.context() != null
                ? clientResponse.context().get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT)
                : null;
        if (docs == null && clientResponse.chatResponse() != null && clientResponse.chatResponse().getMetadata() != null)
        {
            docs = clientResponse.chatResponse().getMetadata().get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT);
        }

        if (!(docs instanceof List<?> list) || list.isEmpty())
        {
            return Collections.emptyList();
        }

        Map<String, CitationDto> uniqueCitations = new LinkedHashMap<>();
        for (Object item : list)
        {
            if (item instanceof Document document)
            {
                String sourceFile = (String) document.getMetadata().getOrDefault("source", "manual.pdf");
                int pageNumber = 0;
                Object pageObj = document.getMetadata().get("page-number");
                if (pageObj instanceof Number num)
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
