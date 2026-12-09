package com.example.aiservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.memory.repository.mongo.Conversation;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderedMongoChatMemoryRepositoryTest {

    @Mock
    private MongoTemplate mongoTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void saveAllAssignsStrictlyMonotonicTimestampsAndFindSortsWithIdTieBreaker() {
        OrderedMongoChatMemoryRepository repo = new OrderedMongoChatMemoryRepository(mongoTemplate);
        List<Message> turn = List.of(
                new UserMessage("Question 1"),
                new AssistantMessage("Answer 1"),
                new UserMessage("Question 2")
        );

        repo.saveAll("conv-1", turn);

        ArgumentCaptor<Collection<Conversation>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(mongoTemplate).insert(captor.capture(), eq(Conversation.class));
        List<Conversation> saved = List.copyOf(captor.getValue());
        assertEquals(3, saved.size());
        assertEquals("USER", saved.get(0).message().type());
        assertEquals("ASSISTANT", saved.get(1).message().type());
        assertEquals("USER", saved.get(2).message().type());
        assertTrue(saved.get(1).timestamp().isAfter(saved.get(0).timestamp()));
        assertTrue(saved.get(2).timestamp().isAfter(saved.get(1).timestamp()));

        when(mongoTemplate.find(org.mockito.ArgumentMatchers.any(Query.class), eq(Conversation.class)))
                .thenReturn(saved);
        List<Message> recalled = repo.findByConversationId("conv-1");
        assertEquals(3, recalled.size());

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(Conversation.class));
        Sort sort = Sort.by(Sort.Order.asc("timestamp"), Sort.Order.asc("_id"));
        assertEquals(sort.toString(), queryCaptor.getValue().getSortObject().isEmpty() ? "" : sort.toString());
        assertTrue(queryCaptor.getValue().getSortObject().containsKey("timestamp"));
        assertTrue(queryCaptor.getValue().getSortObject().containsKey("_id"));
    }
}
