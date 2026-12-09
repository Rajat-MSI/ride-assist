package com.example.aiservice.controller;

import com.example.aiservice.dto.ChatMessageDto;
import com.example.aiservice.dto.UserChatRequest;
import com.example.aiservice.dto.UserChatResponse;
import com.example.aiservice.service.ChatService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/ai/chat")
public class ChatController {

    @Autowired
    private ChatService chatService;

    /**
     * Synchronous blocking chat endpoint.
     * Returns UserChatResponse containing assistant response text and citations.
     */
    @PostMapping
    public ResponseEntity<UserChatResponse> chat(
            @RequestHeader(value = "X-User-Email", required = false) String userEmail,
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestHeader(value = "X-User-Phone", required = false) String userPhone,
            @RequestBody(required = false) UserChatRequest request) {
        log.info("Received chat request from user [email={}, id={}] for conversation [{}]",
                userEmail, userId, request != null ? request.getConversationId() : null);
        UserChatResponse response = chatService.chat(userEmail, userId, userPhone, request);
        return new ResponseEntity<>(response, HttpStatus.OK);
    }

    /**
     * Reactive streaming chat endpoint.
     * Emits typed SSE events (metadata, token, done, error) and exposes X-Conversation-Id header.
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<Flux<ServerSentEvent<Object>>> streamChat(
            @RequestHeader(value = "X-User-Email", required = false) String userEmail,
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestHeader(value = "X-User-Phone", required = false) String userPhone,
            @RequestBody(required = false) UserChatRequest request) {
        String conversationId = chatService.resolveConversationId(request);
        log.info("Received streaming chat request from user [email={}, id={}] for conversation [{}]",
                userEmail, userId, conversationId);
        Flux<ServerSentEvent<Object>> stream = chatService.streamChat(userEmail, userId, userPhone, request, conversationId);
        return ResponseEntity.ok()
                .header("X-Conversation-Id", conversationId)
                .body(stream);
    }

    /**
     * Retrieves multi-turn conversation history for the given conversation ID.
     */
    @GetMapping("/history/{conversationId}")
    public ResponseEntity<List<ChatMessageDto>> getChatHistory(
            @RequestHeader(value = "X-User-Email", required = false) String userEmail,
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestHeader(value = "X-User-Phone", required = false) String userPhone,
            @PathVariable String conversationId) {
        List<ChatMessageDto> history = chatService.getChatHistory(userEmail, userId, userPhone, conversationId);
        return new ResponseEntity<>(history, HttpStatus.OK);
    }

    /**
     * Clears multi-turn conversation memory for the given conversation ID.
     */
    @DeleteMapping("/history/{conversationId}")
    public ResponseEntity<Void> clearChatHistory(
            @RequestHeader(value = "X-User-Email", required = false) String userEmail,
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestHeader(value = "X-User-Phone", required = false) String userPhone,
            @PathVariable String conversationId) {
        log.info("Clearing chat history for user [email={}, id={}] and conversation [{}]",
                userEmail, userId, conversationId);
        chatService.clearChatHistory(userEmail, userId, userPhone, conversationId);
        return ResponseEntity.noContent().build();
    }
}
