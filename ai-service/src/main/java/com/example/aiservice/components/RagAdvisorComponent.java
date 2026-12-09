package com.example.aiservice.components;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.stream.Collectors;

@Slf4j
@Service
public class RagAdvisorComponent
{
    private static final double SIMILARITY_THRESHOLD = 0.58;
    private static final int TOP_K_PER_SUB_QUERY = 2;
    private static final int MAX_TOTAL_DOCUMENTS = 4;

    @Autowired
    private VectorStore vectorStore;

    @Autowired(required = false)
    private MongoTemplate mongoTemplate;

    @Value("${spring.ai.vectorstore.mongodb.collection-name:manuals_db}")
    private String vectorCollectionName = "manuals_db";

    @Value("${app.ollama.query-rewrite-max-tokens:2048}")
    private int queryRewriteMaxTokens = 2048;

    @Value("${app.ollama.llm-query-rewrite-mode:smart}")
    private String llmQueryRewriteMode = "smart";

    @Autowired
    private ChatClient.Builder chatClientBuilder;

    @Autowired
    private OllamaChatOptions defaultOllamaChatOptions;

    @Autowired
    @Qualifier("ragSystemPromptTemplate")
    private PromptTemplate ragPromptTemplate;

    @Autowired
    @Qualifier("queryRewritePromptTemplate")
    private PromptTemplate queryRewritePromptTemplate;

    @Autowired
    @Qualifier("emptyContextPrompt")
    private PromptTemplate emptyContextPrompt;

    @Autowired
    @Qualifier("conversationalPromptTemplate")
    private PromptTemplate conversationalPromptTemplate;

    public boolean hasIndexedManual(String brand, String model)
    {
        if (brand == null || brand.isBlank() || model == null || model.isBlank())
        {
            return false;
        }
        if (mongoTemplate == null)
        {
            return true;
        }
        String normalizedBrand = brand.trim().toLowerCase(Locale.ROOT);
        String normalizedModel = model.trim().toLowerCase(Locale.ROOT);
        Query existsQuery = Query.query(
                Criteria.where("metadata.brand").is(normalizedBrand)
                        .and("metadata.model").is(normalizedModel)
        ).limit(1);
        return mongoTemplate.exists(existsQuery, vectorCollectionName);
    }

    public RetrievalAugmentationAdvisor ragAdvisor(String brand, String model)
    {
        Filter.Expression filter = null;
        boolean bikeExist = brand != null && !brand.isBlank() && model != null && !model.isBlank();
        if (bikeExist)
        {
            FilterExpressionBuilder expBuilder = new FilterExpressionBuilder();
            filter = expBuilder.and(
                    expBuilder.eq("brand", brand.trim().toLowerCase(Locale.ROOT)),
                    expBuilder.eq("model", model.trim().toLowerCase(Locale.ROOT))
            ).build();
            log.debug("building vector store filter: brand='{}' AND model='{}'", brand, model);
        }

        MultiQueryVectorRetriever documentRetriever = new MultiQueryVectorRetriever(
                vectorStore,
                filter,
                SIMILARITY_THRESHOLD,
                TOP_K_PER_SUB_QUERY,
                MAX_TOTAL_DOCUMENTS
        );

        ChatOptions.Builder transformOptionsBuilder = defaultOllamaChatOptions.mutate()
                .maxTokens(queryRewriteMaxTokens);

        ChatClient.Builder transformClientBuilder = chatClientBuilder.clone()
                .defaultAdvisors(new SimpleLoggerAdvisor())
                .defaultOptions(transformOptionsBuilder);

        BikeQueryRewriteTransformer rewriteQueryTransformer = new BikeQueryRewriteTransformer(
                transformClientBuilder,
                queryRewritePromptTemplate,
                brand,
                model,
                BikeQueryRewriteTransformer.LlmRewriteMode.fromConfig(llmQueryRewriteMode)
        );

        BikeContextualQueryAugmenter queryAugmenter = new BikeContextualQueryAugmenter(
                ragPromptTemplate,
                emptyContextPrompt,
                conversationalPromptTemplate,
                documents -> documents.stream()
                        .map(doc -> String.format("=== MANUAL EXCERPT [Page %s] ===\n%s",
                                doc.getMetadata().getOrDefault("page-number", "N/A"),
                                doc.getText()))
                        .collect(Collectors.joining("\n\n")),
                brand,
                model,
                false
        );

        return RetrievalAugmentationAdvisor.builder()
                .documentRetriever(documentRetriever)
                .queryTransformers(rewriteQueryTransformer)
                .queryAugmenter(queryAugmenter)
                .build();
    }
}
