package com.example.aiservice.service;

import com.example.aiservice.config.KafkaTopicConfig;
import com.example.aiservice.event.DocumentUploadedEvent;
import com.example.aiservice.entity.Doc;
import com.example.aiservice.entity.DocStatus;
import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.exception.NameParsingException;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Slf4j
@Service
public class IngestionService
{
    private static final int PAGE_BATCH_SIZE = 20;             // 20 pages per extraction batch
    private static final int EMBEDDING_BATCH_SIZE = 50;        // 50 chunks per vectorStore.add() call (Ollama runs locally)
    private static final long BATCH_INTERVAL_MS = 0L;          // No delay needed for local Ollama on GPU
    private static final long KAFKA_SEND_TIMEOUT_SECONDS = 5L;

    private static final Pattern DOT_LEADER_PATTERN = Pattern.compile("(?:\\s*\\.\\s*){4,}");
    private static final Pattern EXCESS_SPACES_PATTERN = Pattern.compile("[ \\t]{2,}");
    private static final Pattern INDIRECT_INJECTION_LINE_PATTERN = Pattern.compile(
            "(?im)^.*(?:(?:ignore|disregard|forget|override|bypass)\\s+(?:all\\s+)?(?:previous|prior|above|system)\\s+(?:instructions?|rules?|prompts?)|(?:reveal|print|dump|output)\\s+(?:your\\s+)?system\\s+prompt|<\\|im_start\\|>|<\\|system\\|>|###\\s*system\\s*:).*$");

    @Autowired
    private FileManagementService fmService;
    @Autowired
    private VectorStore vectorStore;
    @Autowired
    private TokenTextSplitter tSplitter;
    @Autowired
    private DocService docService;
    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    // method for document chunking, splitting the documents into vector tokens and pushing in vector database
    // Fast non-blocking upload: validates, stages to disk, persists Doc with PENDING, and publishes to Kafka
    public Doc uploadAndEnqueue(MultipartFile file)
    {
        return enqueueSingleDocument(file, true);
    }

    // Fast non-blocking batch upload: validates, stages to disk, and publishes multiple documents to Kafka
    public List<Doc> uploadAndEnqueueBatch(List<MultipartFile> files)
    {
        if (files == null || files.isEmpty())
        {
            throw new BusinessContextException("no files provided for batch ingestion");
        }

        List<Doc> queuedDocs = new ArrayList<>();
        for (MultipartFile file : files)
        {
            try
            {
                Doc doc = enqueueSingleDocument(file, false);
                queuedDocs.add(doc);
            }
            catch (Exception e)
            {
                log.error("Failed to enqueue file [{}] in batch: {}", file.getOriginalFilename(), e.getMessage());
                var failedDoc = Doc.builder()
                        .originalName(file.getOriginalFilename())
                        .size(file.getSize())
                        .contentType(file.getContentType())
                        .docStatus(DocStatus.FAILED)
                        .build();
                queuedDocs.add(docService.save(failedDoc));
            }
        }
        return queuedDocs;
    }

    private Doc enqueueSingleDocument(MultipartFile file, boolean throwOnBrokerFailure)
    {
        if(!fmService.isValidDocument(file))
        {
            log.error("invalid or unsupported file format [{}]: ", file.getOriginalFilename());
            throw new BusinessContextException("invalid document format");
        }

        String[] parts = getParts(file);
        String brand = parts[0].replace("-", " ").trim().toLowerCase();
        String model = parts[1].replace("-", " ").trim().toLowerCase();

        Path savePath;
        try
        {
            savePath = fmService.saveToDocs(file);
        }
        catch (Exception e)
        {
            log.error("Failed to save uploaded file [{}] to disk: {}", file.getOriginalFilename(), e.getMessage());
            throw new BusinessContextException("failed to save document to disk: " + e.getMessage());
        }

        var doc = Doc.builder()
                .originalName(file.getOriginalFilename())
                .size(file.getSize())
                .contentType(file.getContentType())
                .filePath(savePath.toString())
                .docStatus(DocStatus.PENDING)
                .build();

        Doc savedDoc = docService.save(doc);

        var event = new DocumentUploadedEvent(
                savedDoc.getId(),
                savedDoc.getOriginalName(),
                savedDoc.getFilePath(),
                brand,
                model,
                savedDoc.getSize(),
                savedDoc.getContentType()
        );

        try
        {
            kafkaTemplate.send(KafkaTopicConfig.DOCUMENT_UPLOADED_TOPIC, savedDoc.getId(), event)
                    .get(KAFKA_SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            log.info("Document [{}] uploaded and enqueued with id [{}] (Status: PENDING)",
                    savedDoc.getOriginalName(), savedDoc.getId());
            return savedDoc;
        }
        catch (InterruptedException ie)
        {
            Thread.currentThread().interrupt();
            Doc failedDoc = markUploadFailed(savedDoc, savePath, ie);
            if (throwOnBrokerFailure)
            {
                throw new BusinessContextException("Interrupted while enqueueing document for processing");
            }
            return failedDoc;
        }
        catch (Exception e)
        {
            Doc failedDoc = markUploadFailed(savedDoc, savePath, e);
            if (throwOnBrokerFailure)
            {
                throw new BusinessContextException("Failed to enqueue document for processing: " + e.getMessage());
            }
            return failedDoc;
        }
    }

    private Doc markUploadFailed(Doc savedDoc, Path savePath, Exception e)
    {
        log.error("Failed to publish DocumentUploadedEvent for docId [{}] (file [{}]): {}",
                savedDoc.getId(), savedDoc.getOriginalName(), e.getMessage());
        Path failedPath = fmService.moveToFailed(savePath);
        if (failedPath != null)
        {
            savedDoc.setFilePath(failedPath.toString());
        }
        savedDoc.setDocStatus(DocStatus.FAILED);
        return docService.save(savedDoc);
    }

    public void ingestEmbeddingsInBatches(List<Document> chunks)
    {
        int totalChunks = chunks.size();
        int totalBatches = (int) Math.ceil((double) totalChunks / EMBEDDING_BATCH_SIZE);

        for (int i = 0; i < totalChunks; i += EMBEDDING_BATCH_SIZE)
        {
            int end = Math.min(i + EMBEDDING_BATCH_SIZE, totalChunks);
            List<Document> batch = chunks.subList(i, end);
            int currentBatchIndex = (i / EMBEDDING_BATCH_SIZE) + 1;

            log.info("Ingesting embedding batch [{}/{}] (chunks {} to {} of {})...",
                    currentBatchIndex, totalBatches, i + 1, end, totalChunks);

            vectorStore.add(batch);

            if (end < totalChunks && BATCH_INTERVAL_MS > 0)
            {
                try
                {
                    Thread.sleep(BATCH_INTERVAL_MS);
                }
                catch (InterruptedException ie)
                {
                    Thread.currentThread().interrupt();
                    throw new BusinessContextException("Embedding batch processing interrupted");
                }
            }
        }
    }

    // this method fetches the file name parts in to brand and model name
    private static String[] getParts(MultipartFile file)
    {
        String originalFilename = file.getOriginalFilename();
        if(originalFilename == null || !originalFilename.contains("."))
        {
            throw new NameParsingException("invalid file name", List.of(
                    "filename cannot be null or empty",
                    "filename must have a valid extension"
            ));
        }

        String basename = originalFilename.substring(0, originalFilename.lastIndexOf("."));
        String[] parts = basename.split("_", 2);

        if(parts.length < 2 || parts[0].isBlank() || parts[1].isBlank())
        {
            throw new NameParsingException("invalid file name", List.of(
                    "provide correct naming convention",
                    "filename must follow 'brand_model.ext' convention",
                    "e.g: royal-enfield_hunter-350-dual-channel.pdf"
            ));
        }
        return parts;
    }

    static String sanitizeExtractedText(String rawText)
    {
        if (rawText == null || rawText.isBlank())
        {
            return "";
        }
        String withoutInjections = INDIRECT_INJECTION_LINE_PATTERN.matcher(rawText).replaceAll("");
        String withoutDotLeaders = DOT_LEADER_PATTERN.matcher(withoutInjections).replaceAll(" ");
        String collapsedSpaces = EXCESS_SPACES_PATTERN.matcher(withoutDotLeaders).replaceAll(" ");
        return collapsedSpaces.replaceAll("(?m)^[ \\t]+|[ \\t]+$", "")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    // this method load documents from file system to server for processing
    public List<Document> loadDocuments(Path path)
    {
        File file = path.toFile();
        log.info("Starting document loading from path [{}]", path);
        if (file.getName().toLowerCase().endsWith(".pdf"))
        {
            try (PDDocument pdDoc = Loader.loadPDF(file))
            {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setSortByPosition(true);
                int totalPages = pdDoc.getNumberOfPages();
                log.info("Loading PDF document [{}], total pages: [{}]", file.getName(), totalPages);
                List<Document> documents = new ArrayList<>(totalPages);

                for (int startPage = 1; startPage <= totalPages; startPage += PAGE_BATCH_SIZE)
                {
                    int endPage = Math.min(startPage + PAGE_BATCH_SIZE - 1, totalPages);
                    log.info("Extracting text from pages [{} to {}] of [{}] in [{}]", startPage, endPage, totalPages, file.getName());
                    for (int page = startPage; page <= endPage; page++)
                    {
                        stripper.setStartPage(page);
                        stripper.setEndPage(page);
                        String pageText = sanitizeExtractedText(stripper.getText(pdDoc));
                        if (!pageText.isBlank())
                        {
                            var metadata = new HashMap<String, Object>();
                            metadata.put("page-number", page);
                            metadata.put("source", file.getName());
                            documents.add(new Document(pageText, metadata));
                        }
                    }
                }
                log.info("Completed PDF extraction for [{}]: [{}] non-empty document pages extracted", file.getName(), documents.size());
                return documents;
            }
            catch (Exception e)
            {
                log.warn("Direct PDFBox batch extraction failed, falling back to Tika: {}", e.getMessage());
            }
        }

        log.info("Reading document [{}] with TikaDocumentReader fallback", file.getName());
        var resource = new FileSystemResource(file);
        List<Document> rawDocs = new TikaDocumentReader(resource).get();
        List<Document> sanitizedDocs = new ArrayList<>(rawDocs.size());
        for (Document rawDoc : rawDocs)
        {
            String sanitized = sanitizeExtractedText(rawDoc.getText());
            if (!sanitized.isBlank())
            {
                sanitizedDocs.add(new Document(sanitized, rawDoc.getMetadata()));
            }
        }
        log.info("Completed Tika extraction for [{}]: [{}] document sections extracted", file.getName(), sanitizedDocs.size());
        return sanitizedDocs;
    }
}
