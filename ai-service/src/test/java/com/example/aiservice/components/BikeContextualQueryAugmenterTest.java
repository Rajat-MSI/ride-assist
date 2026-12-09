package com.example.aiservice.components;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BikeContextualQueryAugmenterTest
{
    private final PromptTemplate ragTemplate = new PromptTemplate(
            "Bike={brand} {model}\nContext:\n{context}\nQuestion={query}");
    private final PromptTemplate emptyTemplate = new PromptTemplate(
            "Empty={brand} {model}\nQuestion={query}");
    private final PromptTemplate conversationalTemplate = new PromptTemplate(
            "Chat {bikeContext} ask about {bikeTarget}");

    @Test
    void augmentUsesOriginalUserQueryInsteadOfRewrittenSearchKeywords()
    {
        BikeContextualQueryAugmenter augmenter = new BikeContextualQueryAugmenter(
                ragTemplate,
                emptyTemplate,
                conversationalTemplate,
                docs -> "=== MANUAL EXCERPT [Page 100] ===\nTyre pressure Front 32 psi / Rear 36 psi",
                "royal enfield",
                "guerrilla 450",
                false);

        Query rewrittenQuery = Query.builder()
                .text("royal enfield guerrilla 450 rear tyre pressure\nroyal enfield guerrilla 450 periodical maintenance engine oil")
                .context(Map.of(BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY,
                        "What about the rear one and when is the first engine oil change due?"))
                .build();

        Query augmented = augmenter.augment(rewrittenQuery, List.of(new Document("Tyre pressure")));

        assertTrue(augmented.text().contains("Question=What about the rear one and when is the first engine oil change due?"));
        assertTrue(augmented.text().contains("=== MANUAL EXCERPT [Page 100] ==="));
        assertFalse(augmented.text().contains("periodical maintenance engine oil"));
    }

    @Test
    void augmentUsesOriginalUserQueryOnEmptyContext()
    {
        BikeContextualQueryAugmenter augmenter = new BikeContextualQueryAugmenter(
                ragTemplate,
                emptyTemplate,
                conversationalTemplate,
                null,
                "royal enfield",
                "guerrilla 450",
                false);

        Query rewrittenQuery = Query.builder()
                .text("royal enfield guerrilla 450 wifi password carplay pin")
                .context(Map.of(BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY,
                        "What is the Wi-Fi password and Apple CarPlay pairing PIN?"))
                .build();

        Query augmented = augmenter.augment(rewrittenQuery, List.of());

        assertTrue(augmented.text().contains("Empty=royal enfield guerrilla 450"));
        assertTrue(augmented.text().contains("Question=What is the Wi-Fi password and Apple CarPlay pairing PIN?"));
        assertFalse(augmented.text().contains("wifi password carplay pin"));
    }

    @Test
    void augmentUsesConversationalTemplateWhenSkipRagIsTrue()
    {
        BikeContextualQueryAugmenter augmenter = new BikeContextualQueryAugmenter(
                ragTemplate,
                emptyTemplate,
                conversationalTemplate,
                null,
                "royal enfield",
                "guerrilla 450",
                false);

        Query skippedQuery = Query.builder()
                .text("NO_RAG")
                .context(Map.of(
                        BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY, "How are you?",
                        BikeQueryRewriteTransformer.SKIP_RAG_KEY, Boolean.TRUE))
                .build();

        Query augmented = augmenter.augment(skippedQuery, List.of());

        assertTrue(augmented.text().contains("Chat for your royal enfield guerrilla 450 ask about royal enfield guerrilla 450"));
        assertTrue(augmented.text().contains("CURRENT USER MESSAGE:\nHow are you?"));
        assertFalse(augmented.text().contains("Empty="));
    }

    @Test
    void augmentSanitizesTemplatePlaceholdersAndDollarExpressions()
    {
        BikeContextualQueryAugmenter augmenter = new BikeContextualQueryAugmenter(
                ragTemplate,
                emptyTemplate,
                conversationalTemplate,
                docs -> "Excerpts with {context} and ${env.SECRET}",
                "royal enfield",
                "guerrilla 450",
                false);

        Query query = Query.builder()
                .text("royal enfield guerrilla 450 oil")
                .context(Map.of(BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY,
                        "What is {brand} oil and ${java.home}?"))
                .build();

        Query augmented = augmenter.augment(query, List.of(new Document("2.4 L")));

        assertFalse(augmented.text().contains("{brand}"));
        assertFalse(augmented.text().contains("${java.home}"));
        assertFalse(augmented.text().contains("{context}"));
        assertTrue(augmented.text().contains("(brand)"));
        assertTrue(augmented.text().contains("(java.home)"));
    }
}
