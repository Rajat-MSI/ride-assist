package com.example.aiservice.consumer;

import com.example.aiservice.entity.Doc;
import com.example.aiservice.entity.DocStatus;
import com.example.aiservice.event.DocumentExtractedEvent;
import com.example.aiservice.service.DocService;
import com.example.aiservice.service.FileManagementService;
import com.example.aiservice.service.IngestionService;
import com.mongodb.client.result.DeleteResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentIndexingConsumerTest
{
    @Mock
    private IngestionService ingestionService;

    @Mock
    private DocService docService;

    @Mock
    private FileManagementService fmService;

    @Mock
    private TokenTextSplitter tSplitter;

    @Spy
    private JsonMapper jsonMapper = JsonMapper.builder().build();

    @Mock
    private MongoTemplate mongoTemplate;

    @InjectMocks
    private DocumentIndexingConsumer consumer;

    @TempDir
    Path tempDir;

    @Test
    void consumeDocumentExtractedDeletesExistingVectorsBeforeReindexing() throws Exception
    {
        ReflectionTestUtils.setField(consumer, "vectorCollectionName", "manuals_db");

        Path payloadFile = tempDir.resolve("extracted.json");
        Files.writeString(payloadFile, """
                [{"text":"Front tyre pressure 32 psi","metadata":{"page-number":100}}]
                """);
        Path sourceFile = tempDir.resolve("royal-enfield_guerrilla-450.pdf");
        Files.writeString(sourceFile, "pdf-bytes");

        Doc doc = Doc.builder().id("doc-1").originalName("royal-enfield_guerrilla-450.pdf").build();
        when(docService.getDocumentById("doc-1")).thenReturn(doc);
        when(docService.save(any(Doc.class))).thenAnswer(inv -> inv.getArgument(0));
        when(tSplitter.apply(anyList())).thenReturn(List.of(new Document("Front tyre pressure 32 psi")));
        when(mongoTemplate.remove(any(Query.class), eq("manuals_db"))).thenReturn(DeleteResult.acknowledged(5));
        when(fmService.archiveToProcessed(sourceFile)).thenReturn(tempDir.resolve("processed.pdf"));

        DocumentExtractedEvent event = new DocumentExtractedEvent(
                "doc-1",
                "royal-enfield_guerrilla-450.pdf",
                sourceFile.toString(),
                payloadFile.toString(),
                "royal enfield",
                "guerrilla 450",
                1
        );

        consumer.consumeDocumentExtracted(event);

        InOrder order = inOrder(mongoTemplate, ingestionService);
        order.verify(mongoTemplate).remove(any(Query.class), eq("manuals_db"));
        order.verify(ingestionService).ingestEmbeddingsInBatches(anyList());
        assert doc.getDocStatus() == DocStatus.PROCESSED;
    }
}
