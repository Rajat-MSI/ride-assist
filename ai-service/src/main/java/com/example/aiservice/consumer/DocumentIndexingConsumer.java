package com.example.aiservice.consumer;

import com.example.aiservice.config.KafkaTopicConfig;
import com.example.aiservice.entity.Doc;
import com.example.aiservice.entity.DocStatus;
import com.example.aiservice.event.DocumentExtractedEvent;
import com.example.aiservice.service.DocService;
import com.example.aiservice.service.FileManagementService;
import com.example.aiservice.service.IngestionService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class DocumentIndexingConsumer
{
    @Autowired
    private IngestionService ingestionService;
    @Autowired
    private DocService docService;
    @Autowired
    private FileManagementService fmService;
    @Autowired
    private TokenTextSplitter tSplitter;
    @Autowired
    private ObjectMapper objectMapper;

    @KafkaListener(topics = KafkaTopicConfig.DOCUMENT_EXTRACTED_TOPIC, groupId = "ai-service-group")
    public void consumeDocumentExtracted(DocumentExtractedEvent event)
    {
        log.info("Received DocumentExtractedEvent for docId [{}], file [{}]", event.docId(), event.originalName());

        Doc doc;
        try
        {
            doc = docService.getDocumentById(event.docId());
        }
        catch (Exception e)
        {
            log.error("Failed to find document [{}] in MongoDB: {}", event.docId(), e.getMessage());
            return;
        }

        File payloadFile = new File(event.extractedPayloadPath());
        Path sourcePath = Paths.get(event.sourceFilePath());

        try
        {
            // Transition status to INDEXING
            doc.setDocStatus(DocStatus.INDEXING);
            docService.save(doc);

            // Read extracted pages from intermediate payload JSON
            List<Document> documents = readExtractedDocuments(payloadFile);
            if (documents.isEmpty())
            {
                throw new IllegalStateException("Extracted payload is missing or empty for document: " + event.originalName());
            }

            // Token chunk splitting
            List<Document> chunks = tSplitter.apply(documents);
            if (chunks.isEmpty())
            {
                throw new IllegalStateException("No extractable chunks produced for document: " + event.originalName());
            }

            // Enrich chunks with metadata
            String timestamp = Instant.now().toString();
            int chunkIndex = 0;
            for (Document chunk : chunks)
            {
                chunk.getMetadata().put("brand", event.brand());
                chunk.getMetadata().put("model", event.model());
                chunk.getMetadata().put("source", sourcePath.getFileName().toString());
                chunk.getMetadata().putIfAbsent("page-number", ++chunkIndex);
                chunk.getMetadata().put("timestamp", timestamp);
            }

            // Micro-batched vector embedding into MongoDB Atlas VectorStore
            ingestionService.ingestEmbeddingsInBatches(chunks);

            // Archive source file to processed directory
            Path processedPath = fmService.archiveToProcessed(sourcePath);
            doc.setFilePath(processedPath.toString());
            doc.setDocStatus(DocStatus.PROCESSED);
            docService.save(doc);

            log.info("Successfully ingested [{}] chunks for document [{}] (docId: [{}]) and marked as PROCESSED",
                    chunks.size(), event.originalName(), event.docId());
        }
        catch (Exception e)
        {
            log.error("Error occurred while indexing document [{}] (docId: [{}]): {}",
                    event.originalName(), event.docId(), e.getMessage());
            Path failedPath = fmService.moveToFailed(sourcePath);
            doc.setFilePath(failedPath.toString());
            doc.setDocStatus(DocStatus.FAILED);
            docService.save(doc);
        }
        finally
        {
            // Clean up intermediate extracted payload file
            try
            {
                if (payloadFile.exists())
                {
                    Files.deleteIfExists(payloadFile.toPath());
                    log.debug("Deleted intermediate payload file [{}]", payloadFile.getAbsolutePath());
                }
            }
            catch (Exception ex)
            {
                log.warn("Failed to delete intermediate payload file [{}]: {}", payloadFile.getAbsolutePath(), ex.getMessage());
            }
        }
    }

    private List<Document> readExtractedDocuments(File payloadFile) throws Exception
    {
        List<Document> documents = new ArrayList<>();
        if (!payloadFile.exists())
        {
            return documents;
        }

        JsonNode root = objectMapper.readTree(payloadFile);
        if (root.isArray())
        {
            for (JsonNode node : root)
            {
                String text = node.has("text") ? node.get("text").asText() : "";
                Map<String, Object> metadata = node.has("metadata")
                        ? objectMapper.convertValue(node.get("metadata"), new TypeReference<Map<String, Object>>() {})
                        : new HashMap<>();
                String id = node.hasNonNull("id") ? node.get("id").asText() : null;
                documents.add(id != null ? new Document(id, text, metadata) : new Document(text, metadata));
            }
        }
        return documents;
    }
}
