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

//    public void ingestPagesConcurrent(List<Document> pageDocuments)
//    {
//        if(pageDocuments == null || pageDocuments.isEmpty())
//        {
//            log.warn("no pages provided for ingestion");
//        }
//
//        log.info("starting ingestion of pages concurrently");
//
////        submit each page as an independent async task on the page executor pool
//        CompletableFuture<Void> futures = pageDocuments.stream()
//                .map(pageDoc -> CompletableFuture.runAsync(
//                        () ->
//                ))
//    }
}
