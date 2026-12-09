package com.example.aiservice.components;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.rag.Query;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BikeQueryRewriteTransformerTest
{
    @Mock
    private ChatClient.Builder chatClientBuilder;

    @Mock
    private ChatClient chatClient;

    @Mock
    private ChatClient.ChatClientRequestSpec requestSpec;

    @Mock
    private ChatClient.CallResponseSpec callResponseSpec;

    private final PromptTemplate template = new PromptTemplate(
            "Brand={brand} Model={model}\nHistory:\n{history}\nQuery={query}");

    private void stubChatClientResponse(String rewrittenText)
    {
        when(chatClientBuilder.clone()).thenReturn(chatClientBuilder);
        when(chatClientBuilder.build()).thenReturn(chatClient);
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callResponseSpec);
        when(callResponseSpec.content()).thenReturn(rewrittenText);
    }

    @Test
    void transformPreservesOriginalQueryAndExcludesCurrentTurnDuplicateFromHistory()
    {
        stubChatClientResponse("royal enfield guerrilla 450 rear tyre pressure\nroyal enfield guerrilla 450 first service engine oil");

        BikeQueryRewriteTransformer transformer = new BikeQueryRewriteTransformer(
                chatClientBuilder, template, "royal enfield", "guerrilla 450");

        String currentQuestion = "What about the rear one and when is the first engine oil change due?";
        Query input = Query.builder()
                .text(currentQuestion)
                .history(List.of(
                        new UserMessage("What is the front tire pressure?"),
                        new AssistantMessage("Front tyre pressure is 32 psi."),
                        new UserMessage(currentQuestion)
                ))
                .build();

        Query result = transformer.transform(input);

        assertEquals(
                "royal enfield guerrilla 450 rear tyre pressure\nroyal enfield guerrilla 450 first service engine oil",
                result.text());
        assertEquals(currentQuestion, result.context().get(BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY));

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(requestSpec).user(promptCaptor.capture());
        String rendered = promptCaptor.getValue();
        assertTrue(rendered.contains("USER: What is the front tire pressure?"));
        assertTrue(rendered.contains("ASSISTANT: Front tyre pressure is 32 psi."));
        String historySection = rendered.substring(rendered.indexOf("History:"), rendered.indexOf("Query="));
        assertFalse(historySection.contains(currentQuestion));
    }

    @Test
    void transformFallsBackToOriginalTextWhenRewriteReturnsBlank()
    {
        stubChatClientResponse("   ");

        BikeQueryRewriteTransformer transformer = new BikeQueryRewriteTransformer(
                chatClientBuilder, template, "royal enfield", "himalayan 450");

        Query input = new Query("ABS warning lamp ON while riding");
        Query result = transformer.transform(input);

        assertEquals("ABS warning lamp ON while riding", result.text());
        assertEquals("ABS warning lamp ON while riding",
                result.context().get(BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY));
    }

    @Test
    void transformFallsBackToBikeQualifiedOriginalQueryWhenRewriteRefuses()
    {
        stubChatClientResponse("I can't help with that.");

        BikeQueryRewriteTransformer transformer = new BikeQueryRewriteTransformer(
                chatClientBuilder, template, "royal enfield", "guerrilla 450");

        String currentQuestion = "What is the Wi-Fi password and Apple CarPlay pairing PIN?";
        Query result = transformer.transform(new Query(currentQuestion));

        assertEquals("royal enfield guerrilla 450 " + currentQuestion, result.text());
        assertEquals(currentQuestion, result.context().get(BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY));
    }

    @Test
    void transformSetsSkipRagFlagWhenRewriteOutputsNoRagMarker()
    {
        stubChatClientResponse("NO_RAG");

        BikeQueryRewriteTransformer transformer = new BikeQueryRewriteTransformer(
                chatClientBuilder, template, "royal enfield", "guerrilla 450");

        String currentQuestion = "Tell me a funny joke";
        Query result = transformer.transform(new Query(currentQuestion));

        assertEquals(BikeQueryRewriteTransformer.NO_RAG_MARKER, result.text());
        assertEquals(Boolean.TRUE, result.context().get(BikeQueryRewriteTransformer.SKIP_RAG_KEY));
        assertEquals(currentQuestion, result.context().get(BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY));
    }

    @Test
    void transformStripsQwenThinkingTagsBeforeProcessingOutput()
    {
        stubChatClientResponse("<think>Need tyre specs</think>\nroyal enfield guerrilla 450 front tyre pressure psi");

        BikeQueryRewriteTransformer transformer = new BikeQueryRewriteTransformer(
                chatClientBuilder, template, "royal enfield", "guerrilla 450");

        Query result = transformer.transform(new Query("What is the front tire pressure?"));

        assertEquals("royal enfield guerrilla 450 front tyre pressure psi", result.text());
        assertFalse(result.text().contains("<think>"));
    }

    @Test
    void smartModeSkipsLlmAndExpandsCompoundEnglishQueryDeterministically()
    {
        when(chatClientBuilder.clone()).thenReturn(chatClientBuilder);
        when(chatClientBuilder.build()).thenReturn(chatClient);

        BikeQueryRewriteTransformer transformer = new BikeQueryRewriteTransformer(
                chatClientBuilder, template, "royal enfield", "guerrilla 450",
                BikeQueryRewriteTransformer.LlmRewriteMode.SMART);

        Query result = transformer.transform(new Query("What is the kerb weight and lube qty for my bike?"));

        verify(chatClient, never()).prompt();
        List<String> lines = List.of(result.text().split("\n"));
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("royal enfield guerrilla 450"));
        assertTrue(lines.get(0).contains("kerb weight gross vehicle weight kg"));
        assertTrue(lines.get(1).contains("engine oil capacity dry fill refill grade litres"));
    }

    @Test
    void smartModeKeepsFrontAndRearModifierPairTogetherAndInvokesLlmOnFollowUpHistory()
    {
        stubChatClientResponse("royal enfield guerrilla 450 rear tyre pressure psi");

        BikeQueryRewriteTransformer smartTransformer = new BikeQueryRewriteTransformer(
                chatClientBuilder, template, "royal enfield", "guerrilla 450",
                BikeQueryRewriteTransformer.LlmRewriteMode.SMART);

        Query pairResult = smartTransformer.transform(new Query("What is the front and rear tire pressure?"));
        verify(chatClient, never()).prompt();
        assertFalse(pairResult.text().contains("\n"));
        assertTrue(pairResult.text().contains("tyre pressure solo pillion psi"));

        Query followUp = Query.builder()
                .text("What about the rear one?")
                .history(List.of(
                        new UserMessage("What is the front tire pressure?"),
                        new AssistantMessage("32 psi [Page 18]")
                ))
                .build();
        Query followUpResult = smartTransformer.transform(followUp);
        verify(chatClient).prompt();
        assertEquals("royal enfield guerrilla 450 rear tyre pressure psi", followUpResult.text());
    }
}
