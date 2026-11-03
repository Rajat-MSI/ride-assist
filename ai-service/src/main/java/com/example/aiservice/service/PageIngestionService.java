package com.example.aiservice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
public class PageIngestionService
{
    private final VectorStore vectorStore;
    private final TokenTextSplitter tokenTextSplitter;

    public PageIngestionService(VectorStore vectorStore)
    {
        this.vectorStore = vectorStore;
        this.tokenTextSplitter = TokenTextSplitter.builder()
                .withChunkSize(500)
                .withMinChunkSizeChars(100)
                .withMinChunkLengthToEmbed(5)
                .withMaxNumChunks(1000)
                .withKeepSeparator(true)
                .build();
    }

    // Ingests pages sequentially
    public void ingestPages(List<Document> pageDocuments)
    {
        if (pageDocuments == null || pageDocuments.isEmpty())
        {
            log.warn("no pages provided for ingestion");
            return;
        }

        int totalPages = pageDocuments.size();
        log.info("starting sequential ingestion of {} pages", totalPages);

        for (int i = 0; i < totalPages; i++)
        {
            Document pageDoc = pageDocuments.get(i);
            Object pageNum = pageDoc.getMetadata().getOrDefault("page-number", i + 1);
            Object bikeModel = pageDoc.getMetadata().getOrDefault("bike-model", "unknown");

            log.info("ingesting page [{}/{}] (page-number: {}) for model [{}]", i + 1, totalPages, pageNum, bikeModel);
            processAndStoreSinglePage(pageDoc);
        }

        log.info("all {} pages have been successfully chunked and saved to vector store", totalPages);
    }

    // Deprecated alias for backward compatibility
    public void ingestPagesConcurrent(List<Document> pageDocuments)
    {
        ingestPages(pageDocuments);
    }

    // Process an individual page, preserve metadata and write embeddings to mongodb
    private void processAndStoreSinglePage(Document document)
    {
        Object pageNum = document.getMetadata().getOrDefault("page-number", "unknown");
        Object bikeModel = document.getMetadata().getOrDefault("bike-model", "unknown");

        try
        {
            List<Document> chunks = tokenTextSplitter.apply(List.of(document));
            for (Document chunk : chunks)
            {
                chunk.getMetadata().put("bike-model", bikeModel);
                chunk.getMetadata().put("page-number", pageNum);
            }
            vectorStore.add(chunks);
            log.debug("indexed page [{}] for model [{}] ({} chunks created)", pageNum, bikeModel, chunks.size());
        }
        catch (Exception e)
        {
            log.error("failed to ingest page [{}] for model [{}]: {}", pageNum, bikeModel, e.getMessage(), e);
            throw new RuntimeException("error ingesting page " + pageNum, e);
        }
    }
}
