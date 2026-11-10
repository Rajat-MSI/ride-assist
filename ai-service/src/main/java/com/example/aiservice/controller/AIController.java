package com.example.aiservice.controller;

import com.example.aiservice.entity.Doc;
import com.example.aiservice.service.DocService;
import com.example.aiservice.service.IngestionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/ai")
public class AIController
{
    @Autowired
    private IngestionService ingestionService;
    @Autowired
    private DocService docService;

    // Fast non-blocking upload: saves to disk, queues in Kafka, returns 202 Accepted in <150ms
    @PostMapping("/doc/ingest")
    public ResponseEntity<Doc> ingestDocument(@RequestParam("file") MultipartFile file)
    {
        Doc doc = ingestionService.uploadAndEnqueue(file);
        return new ResponseEntity<>(doc, HttpStatus.ACCEPTED);
    }

    // Fast non-blocking batch upload: saves multiple files to disk, queues each in Kafka, returns 202 Accepted
    @PostMapping("/doc/ingest/batch")
    public ResponseEntity<List<Doc>> ingestMultipleDocuments(@RequestParam("files") List<MultipartFile> files)
    {
        List<Doc> docs = ingestionService.uploadAndEnqueueBatch(files);
        return new ResponseEntity<>(docs, HttpStatus.ACCEPTED);
    }

    // Fetch all documents from MongoDB
    @GetMapping("/doc")
    public ResponseEntity<List<Doc>> fetchDocument()
    {
        return new ResponseEntity<>(docService.fetchDocument(), HttpStatus.OK);
    }

    // Polling endpoint to check live document ingestion status
    @GetMapping("/doc/status/{docId}")
    public ResponseEntity<Doc> getDocumentById(@PathVariable String docId)
    {
        Doc doc = docService.getDocumentById(docId);
        return new ResponseEntity<>(doc, HttpStatus.OK);
    }

    // Fetching all documents by query parameter status
    @GetMapping("/doc/{status}")
    public ResponseEntity<List<Doc>> fetchDocumentByStatus(@PathVariable String status)
    {
        return new ResponseEntity<>(docService.fetchDocumentByStatus(status), HttpStatus.OK);
    }
}
