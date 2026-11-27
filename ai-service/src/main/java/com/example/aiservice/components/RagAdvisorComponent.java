package com.example.aiservice.components;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.ai.rag.preretrieval.query.transformation.RewriteQueryTransformer;
import org.springframework.ai.rag.preretrieval.query.transformation.TranslationQueryTransformer;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.stream.Collectors;

@Slf4j
@Service
public class RagAdvisorComponent
{
    @Autowired
    private VectorStore vectorStore;

    @Autowired
    private ChatClient.Builder chatClientBuilder;

    @Autowired
    @Qualifier("ragSystemPromptTemplate")
    private PromptTemplate ragPromptTemplate;

    @Autowired
    @Qualifier("queryRewritePromptTemplate")
    private PromptTemplate queryRewritePromptTemplate;

    @Autowired
    @Qualifier("emptyContextPrompt")
    private PromptTemplate emptyContextPrompt;

    public RetrievalAugmentationAdvisor ragAdvisor(String brand, String model)
    {
        Filter.Expression filter = null;
        if (brand != null && !brand.isBlank() && model != null && !model.isBlank())
        {
            FilterExpressionBuilder expBuilder = new FilterExpressionBuilder();
            filter = expBuilder.and(
                    expBuilder.eq("brand", brand.trim().toLowerCase()),
                    expBuilder.eq("model", model.trim().toLowerCase())
            ).build();
            log.debug("building vector store filter: brand='{}' AND model='{}'", brand, model);
        }

        VectorStoreDocumentRetriever.Builder retrieverBuilder = VectorStoreDocumentRetriever.builder()
                .vectorStore(vectorStore)
                .topK(4)
                .similarityThreshold(0.70);
        if(filter != null)
        {
            retrieverBuilder.filterExpression(filter);
        }

        TranslationQueryTransformer translationQueryTransformer = TranslationQueryTransformer.builder()
                .chatClientBuilder(chatClientBuilder)
                .targetLanguage("english")
                .build();

        ContextualQueryAugmenter queryAugmenter = ContextualQueryAugmenter.builder()
                .promptTemplate(ragPromptTemplate)
                .emptyContextPromptTemplate(emptyContextPrompt)
                .allowEmptyContext(true)
                .documentFormatter(documents ->
                    documents.stream().map(doc -> String.format("[Source: %s, Page: %s]\n%s",
                            doc.getMetadata().getOrDefault("source","manual.pdf"),
                            doc.getMetadata().getOrDefault("page-number","N/A"),
                            doc.getText())).collect(Collectors.joining("\n\n"))
                ).build();

        RewriteQueryTransformer rewriteQueryTransformer = RewriteQueryTransformer.builder()
                .chatClientBuilder(chatClientBuilder)
                .promptTemplate(queryRewritePromptTemplate)
                .build();

        return RetrievalAugmentationAdvisor.builder()
                .documentRetriever(retrieverBuilder.build())
                .queryTransformers(translationQueryTransformer,rewriteQueryTransformer)
                .queryAugmenter(queryAugmenter)
                .build();
    }
}
