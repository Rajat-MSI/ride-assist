package com.example.aiservice.consumer;

import com.example.aiservice.config.KafkaTopicConfig;
import com.example.aiservice.entity.Doc;
import com.example.aiservice.entity.DocStatus;
import com.example.aiservice.event.DocumentExtractedEvent;
import com.example.aiservice.event.DocumentUploadedEvent;
import com.example.aiservice.service.DocService;
import com.example.aiservice.service.FileManagementService;
import com.example.aiservice.service.IngestionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class DocumentLoadConsumer
{
    private static final long KAFKA_SEND_TIMEOUT_SECONDS = 10L;

    @Autowired
    private IngestionService ingestionService;
    @Autowired
    private DocService docService;
    @Autowired
    private FileManagementService fmService;
    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;
    @Autowired
    private JsonMapper jsonMapper;

    @KafkaListener(topics = KafkaTopicConfig.DOCUMENT_UPLOADED_TOPIC, groupId = "ai-service-group")
    public void consumeDocumentUploaded(DocumentUploadedEvent event)
    {
        log.info("Received DocumentUploadedEvent for docId [{}], file [{}]", event.docId(), event.originalName());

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

        Path sourcePath = Paths.get(event.filePath());
        File payloadFile = null;
        try
        {
            // Transition status to PARSING
            doc.setDocStatus(DocStatus.PARSING);
            docService.save(doc);

            // Execute seekable page-batched text extraction
            log.info("Starting text extraction for docId [{}], source path [{}]", event.docId(), sourcePath);
            List<Document> documents = ingestionService.loadDocuments(sourcePath);
            if (documents.isEmpty())
            {
                throw new IllegalStateException("No extractable text found in document: " + event.originalName());
            }

            // Write extracted pages to an intermediate JSON file on disk
            String payloadFileName = event.docId() + "_extracted.json";
            payloadFile = sourcePath.getParent().resolve(payloadFileName).toFile();
            jsonMapper.writeValue(payloadFile, documents);

            log.info("Successfully extracted [{}] pages/sections for document [{}] (docId: [{}]), saved payload to [{}]",
                    documents.size(), event.originalName(), event.docId(), payloadFile.getAbsolutePath());

            // Emit DocumentExtractedEvent to document-extracted-topic
            var extractedEvent = new DocumentExtractedEvent(
                    event.docId(),
                    event.originalName(),
                    event.filePath(),
                    payloadFile.getAbsolutePath(),
                    event.brand(),
                    event.model(),
                    documents.size()
            );

            kafkaTemplate.send(KafkaTopicConfig.DOCUMENT_EXTRACTED_TOPIC, event.docId(), extractedEvent)
                    .get(KAFKA_SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            log.info("Published DocumentExtractedEvent for document [{}] (docId: [{}])", event.originalName(), event.docId());
        }
        catch (Exception e)
        {
            if (e instanceof InterruptedException)
            {
                Thread.currentThread().interrupt();
            }
            log.error("Error occurred while loading/extracting document [{}] (docId: [{}]): {}",
                    event.originalName(), event.docId(), e.getMessage());
            if (payloadFile != null && payloadFile.exists())
            {
                try
                {
                    Files.deleteIfExists(payloadFile.toPath());
                }
                catch (Exception ex)
                {
                    log.warn("Failed to clean up intermediate payload file [{}]: {}", payloadFile.getAbsolutePath(), ex.getMessage());
                }
            }
            Path failedPath = fmService.moveToFailed(sourcePath);
            if (failedPath != null)
            {
                doc.setFilePath(failedPath.toString());
            }
            doc.setDocStatus(DocStatus.FAILED);
            docService.save(doc);
        }
    }
}
