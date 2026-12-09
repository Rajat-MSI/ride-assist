package com.example.aiservice.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.repository.mongo.Conversation;
import org.springframework.ai.chat.memory.repository.mongo.MongoChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.util.Assert;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * MongoDB {@link ChatMemoryRepository} preserving strict message ordering across batch saves.
 * Workaround for Spring AI's default {@link MongoChatMemoryRepository}, which stamps all messages
 * with the same millisecond-truncated {@link Instant#now()} and sorts without an {@code _id} tie-breaker,
 * risking reversed USER/ASSISTANT turn order on multi-turn recall.
 */
@Slf4j
public class OrderedMongoChatMemoryRepository implements ChatMemoryRepository {

    private final MongoTemplate mongoTemplate;

    public OrderedMongoChatMemoryRepository(MongoTemplate mongoTemplate) {
        Assert.notNull(mongoTemplate, "mongoTemplate must not be null");
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public List<String> findConversationIds() {
        return this.mongoTemplate.query(Conversation.class)
                .distinct("conversationId")
                .as(String.class)
                .all();
    }

    @Override
    public List<Message> findByConversationId(String conversationId) {
        Query query = Query.query(Criteria.where("conversationId").is(conversationId))
                .with(Sort.by(Sort.Order.asc("timestamp"), Sort.Order.asc("_id")));
        List<Conversation> conversations = this.mongoTemplate.find(query, Conversation.class);
        return conversations.stream()
                .map(MongoChatMemoryRepository::mapMessage)
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    public void saveAll(String conversationId, List<Message> messages) {
        Assert.hasText(conversationId, "conversationId cannot be empty");
        Assert.notNull(messages, "messages cannot be null");

        List<Message> persistableMessages = messages.stream()
                .filter(m -> !(m instanceof ToolResponseMessage)
                        && !(m instanceof AssistantMessage am && am.hasToolCalls()))
                .toList();
        if (persistableMessages.size() < messages.size()) {
            log.warn("OrderedMongoChatMemoryRepository filtered {} non-persistable tool call messages for conversation: {}",
                    messages.size() - persistableMessages.size(), conversationId);
        }

        deleteByConversationId(conversationId);
        if (persistableMessages.isEmpty()) {
            return;
        }

        Instant baseTimestamp = Instant.now();
        List<Conversation> conversations = new ArrayList<>(persistableMessages.size());
        for (int i = 0; i < persistableMessages.size(); i++) {
            Message message = persistableMessages.get(i);
            conversations.add(new Conversation(
                    conversationId,
                    new Conversation.Message(message.getText(), message.getMessageType().name(), message.getMetadata()),
                    baseTimestamp.plusMillis(i)
            ));
        }
        this.mongoTemplate.insert(conversations, Conversation.class);
    }

    @Override
    public void deleteByConversationId(String conversationId) {
        this.mongoTemplate.remove(
                Query.query(Criteria.where("conversationId").is(conversationId)),
                Conversation.class
        );
    }
}
