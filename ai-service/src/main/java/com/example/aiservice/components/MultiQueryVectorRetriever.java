package com.example.aiservice.components;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Multi-query vector retriever supporting compound/multi-part questions.
 * Splits newline-separated search sub-queries produced by {@link BikeQueryRewriteTransformer},
 * executes similarity searches in parallel, filters near-empty cover/NOTES boilerplate chunks,
 * and merges results round-robin with deduplication so one topic cannot crowd out secondary topics.
 */
@Slf4j
public class MultiQueryVectorRetriever implements DocumentRetriever
{
    private static final int MAX_SUB_QUERIES = 6;
    private static final int MIN_MEANINGFUL_CHARS = 75;
    private static final ExecutorService SEARCH_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private final VectorStore vectorStore;
    private final Filter.Expression filterExpression;
    private final double similarityThreshold;
    private final int topKPerSubQuery;
    private final int maxTotalDocuments;

    public MultiQueryVectorRetriever(
            VectorStore vectorStore,
            Filter.Expression filterExpression,
            double similarityThreshold,
            int topKPerSubQuery,
            int maxTotalDocuments)
    {
        Assert.notNull(vectorStore, "vectorStore cannot be null");
        this.vectorStore = vectorStore;
        this.filterExpression = filterExpression;
        this.similarityThreshold = similarityThreshold;
        this.topKPerSubQuery = Math.max(1, topKPerSubQuery);
        this.maxTotalDocuments = Math.max(1, maxTotalDocuments);
    }

    @Override
    public List<Document> retrieve(Query query)
    {
        Assert.notNull(query, "query cannot be null");
        if (shouldSkipRetrieval(query))
        {
            log.debug("Skipping vector retrieval for non-RAG query");
            return List.of();
        }

        List<String> subQueries = parseSubQueries(query.text());
        if (subQueries.isEmpty())
        {
            return List.of();
        }

        if (subQueries.size() == 1)
        {
            return executeSearch(subQueries.getFirst(), maxTotalDocuments);
        }

        int perQueryLimit = Math.max(topKPerSubQuery, (int) Math.ceil((double) maxTotalDocuments / subQueries.size()) + 1);
        List<CompletableFuture<List<Document>>> futures = subQueries.stream()
                .map(subQuery -> CompletableFuture.supplyAsync(() -> executeSearch(subQuery, perQueryLimit), SEARCH_EXECUTOR))
                .toList();

        List<List<Document>> perQueryResults = futures.stream()
                .map(CompletableFuture::join)
                .toList();

        return mergeRoundRobin(perQueryResults);
    }

    private boolean shouldSkipRetrieval(Query query)
    {
        if (query.context() != null && Boolean.TRUE.equals(query.context().get(BikeQueryRewriteTransformer.SKIP_RAG_KEY)))
        {
            return true;
        }
        return query.text() != null
                && BikeQueryRewriteTransformer.NO_RAG_MARKER.equalsIgnoreCase(query.text().trim());
    }

    private List<Document> executeSearch(String searchText, int topK)
    {
        SearchRequest.Builder builder = SearchRequest.builder()
                .query(searchText)
                .topK(topK)
                .similarityThreshold(similarityThreshold);

        if (filterExpression != null)
        {
            builder.filterExpression(filterExpression);
        }

        List<Document> docs = vectorStore.similaritySearch(builder.build());
        log.debug("Vector search for '{}' (topK={}, threshold={}) returned {} chunks",
                searchText, topK, similarityThreshold, docs.size());
        return filterBoilerplateChunks(docs);
    }

    private List<Document> filterBoilerplateChunks(List<Document> docs)
    {
        if (docs.isEmpty())
        {
            return docs;
        }
        List<Document> substantive = docs.stream()
                .filter(doc -> doc.getText() != null && doc.getText().trim().length() >= MIN_MEANINGFUL_CHARS)
                .toList();
        return substantive.isEmpty() ? docs : substantive;
    }

    private List<Document> mergeRoundRobin(List<List<Document>> perQueryResults)
    {
        Map<String, Document> merged = new LinkedHashMap<>();
        int maxDepth = perQueryResults.stream().mapToInt(List::size).max().orElse(0);

        for (int rank = 0; rank < maxDepth && merged.size() < maxTotalDocuments; rank++)
        {
            for (List<Document> bucket : perQueryResults)
            {
                if (rank >= bucket.size())
                {
                    continue;
                }
                Document candidate = bucket.get(rank);
                String dedupKey = buildDedupKey(candidate);
                merged.merge(dedupKey, candidate, (existing, replacement) -> {
                    double existingScore = existing.getScore() != null ? existing.getScore() : 0.0;
                    double replacementScore = replacement.getScore() != null ? replacement.getScore() : 0.0;
                    return replacementScore > existingScore ? replacement : existing;
                });

                if (merged.size() >= maxTotalDocuments)
                {
                    break;
                }
            }
        }

        return new ArrayList<>(merged.values());
    }

    private String buildDedupKey(Document document)
    {
        if (StringUtils.hasText(document.getId()))
        {
            return document.getId();
        }
        Object source = document.getMetadata().getOrDefault("source", "unknown");
        Object page = document.getMetadata().getOrDefault("page-number", "0");
        String text = document.getText() != null ? document.getText() : "";
        return source + ":" + page + ":" + text.hashCode();
    }

    static List<String> parseSubQueries(String rawText)
    {
        if (!StringUtils.hasText(rawText))
        {
            return List.of();
        }
        return Arrays.stream(rawText.split("\\r?\\n"))
                .map(String::trim)
                .map(line -> line.replaceFirst("^(?:[-*•]+|\\d+[.)])\\s*", "").trim())
                .filter(StringUtils::hasText)
                .distinct()
                .limit(MAX_SUB_QUERIES)
                .toList();
    }
}
