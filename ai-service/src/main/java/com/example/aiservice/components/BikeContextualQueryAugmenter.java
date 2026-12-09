package com.example.aiservice.components;

import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.generation.augmentation.QueryAugmenter;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public class BikeContextualQueryAugmenter implements QueryAugmenter
{
    private final PromptTemplate promptTemplate;
    private final PromptTemplate emptyContextPromptTemplate;
    private final PromptTemplate conversationalPromptTemplate;
    private final Function<List<Document>, String> documentFormatter;
    private final String brand;
    private final String model;
    private final boolean allowEmptyContext;

    public BikeContextualQueryAugmenter(
            PromptTemplate promptTemplate,
            PromptTemplate emptyContextPromptTemplate,
            Function<List<Document>, String> documentFormatter,
            String brand,
            String model,
            boolean allowEmptyContext)
    {
        this(promptTemplate, emptyContextPromptTemplate, null, documentFormatter, brand, model, allowEmptyContext);
    }

    public BikeContextualQueryAugmenter(
            PromptTemplate promptTemplate,
            PromptTemplate emptyContextPromptTemplate,
            PromptTemplate conversationalPromptTemplate,
            Function<List<Document>, String> documentFormatter,
            String brand,
            String model,
            boolean allowEmptyContext)
    {
        Assert.notNull(promptTemplate, "promptTemplate cannot be null");
        Assert.notNull(emptyContextPromptTemplate, "emptyContextPromptTemplate cannot be null");
        this.promptTemplate = promptTemplate;
        this.emptyContextPromptTemplate = emptyContextPromptTemplate;
        this.conversationalPromptTemplate = conversationalPromptTemplate;
        this.documentFormatter = documentFormatter != null
                ? documentFormatter
                : docs -> docs.stream().map(Document::getText).collect(Collectors.joining("\n\n"));
        this.brand = sanitizeTemplatePlaceholders(StringUtils.hasText(brand) ? brand.trim() : "Unknown");
        this.model = sanitizeTemplatePlaceholders(StringUtils.hasText(model) ? model.trim() : "Unknown");
        this.allowEmptyContext = allowEmptyContext;
    }

    @Override
    public Query augment(Query query, List<Document> documents)
    {
        Assert.notNull(query, "query cannot be null");
        Assert.notNull(documents, "documents cannot be null");

        String userQuestion = sanitizeTemplatePlaceholders(resolveOriginalQuestion(query));

        if (isConversationalSkip(query) && conversationalPromptTemplate != null)
        {
            String bikeTarget = (!"Unknown".equalsIgnoreCase(brand) && !"Unknown".equalsIgnoreCase(model))
                    ? brand + " " + model
                    : "your motorcycle";
            String bikeContext = (!"Unknown".equalsIgnoreCase(brand) && !"Unknown".equalsIgnoreCase(model))
                    ? "for your " + bikeTarget
                    : "for motorcycles";
            String instructions = conversationalPromptTemplate.render(Map.of(
                    "bikeContext", bikeContext,
                    "bikeTarget", bikeTarget
            ));
            return new Query(instructions + "\n\nCURRENT USER MESSAGE:\n" + userQuestion);
        }

        if (documents.isEmpty())
        {
            if (allowEmptyContext)
            {
                return query.mutate().text(userQuestion).build();
            }
            String emptyPrompt = emptyContextPromptTemplate.render(Map.of(
                    "brand", brand,
                    "model", model,
                    "query", userQuestion
            ));
            return new Query(emptyPrompt);
        }

        String formattedContext = sanitizeTemplatePlaceholders(documentFormatter.apply(documents));
        String augmentedPrompt = promptTemplate.render(Map.of(
                "brand", brand,
                "model", model,
                "context", formattedContext,
                "query", userQuestion
        ));
        return new Query(augmentedPrompt);
    }

    /**
     * Neutralizes template/expression delimiters ({, }, $) so user input or document snippets
     * cannot trigger placeholder substitution or template parsing anomalies.
     */
    public static String sanitizeTemplatePlaceholders(String text)
    {
        if (text == null)
        {
            return "";
        }
        return text
                .replace("{", "(")
                .replace("}", ")")
                .replace("$", "");
    }

    private boolean isConversationalSkip(Query query)
    {
        return query.context() != null
                && Boolean.TRUE.equals(query.context().get(BikeQueryRewriteTransformer.SKIP_RAG_KEY));
    }

    private String resolveOriginalQuestion(Query query)
    {
        if (query.context() != null)
        {
            Object original = query.context().get(BikeQueryRewriteTransformer.ORIGINAL_QUERY_KEY);
            if (original instanceof String text && StringUtils.hasText(text))
            {
                return text.trim();
            }
        }
        return query.text();
    }
}
