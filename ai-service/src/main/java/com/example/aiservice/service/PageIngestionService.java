package com.example.aiservice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Slf4j
@Service
public class PageIngestionService
{
    private final VectorStore vectorStore;
    private final Executor pageExecutor;
    private final TokenTextSplitter tokenTextSplitter;

    public PageIngestionService(VectorStore vectorStore, @Qualifier("pageExecutor") Executor pageExecutor)
    {
        this.vectorStore = vectorStore;
        this.pageExecutor = pageExecutor;
        this.tokenTextSplitter = TokenTextSplitter.builder()
                .withChunkSize(500)
                .withMinChunkSizeChars(100)
                .withMinChunkLengthToEmbed(5)
                .withMaxNumChunks(1000)
                .withKeepSeparator(true)
                .build();
    }

//    putting all pages in thread pool for parallel chunking and embedding unit all pages as documents indexed
    public void ingestPagesConcurrent(List<Document> pageDocuments)
    {
        if(pageDocuments == null || pageDocuments.isEmpty())
        {
            log.warn("no pages provided for ingestion");
            return;
        }

        log.info("starting ingestion of pages concurrently");

//        submit each page as an independent async task on the page executor pool
        List<CompletableFuture<Void>> futures = pageDocuments.stream()
                .map(pageDoc -> CompletableFuture.runAsync(
                        () -> processAndStoreSinglePage(pageDoc), pageExecutor
                )).toList();

//        wait for all task to be complete
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        log.info("all {} pages have been successfully chunked and saved to vector store", pageDocuments.size());
    }

//    process an individual page, preserve metadata and writes embeddings to mongodb
    private void processAndStoreSinglePage(Document document)
    {
        Object pageNum = document.getMetadata().getOrDefault("page-number","unknown");
        Object bikeModel = document.getMetadata().getOrDefault("bike-model","unknown");

        try
        {
            List<Document> chunks = tokenTextSplitter.apply(List.of(document));
            for (Document chunk : chunks)
            {
                chunk.getMetadata().put("bike-model",bikeModel);
                chunk.getMetadata().put("page-number",pageNum);
            }
            vectorStore.add(chunks);
            log.debug("indexed page [{}] for model [{}] ({} chunks created)",pageNum,bikeModel,chunks.size());
        }
        catch (Exception e)
        {
            log.error("failed to ingest page [{}] for model [{}]: {}", pageNum,bikeModel,e.getMessage(),e);
            throw new RuntimeException("error ingesting page " + pageNum, e);
        }
    }




}
