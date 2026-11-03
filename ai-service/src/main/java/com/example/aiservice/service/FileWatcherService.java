package com.example.aiservice.service;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.stream.Stream;

@Slf4j
@Service
public class FileWatcherService
{
    @Value("${app.docs-dir:ai-service/src/main/resources/docs}")
    private String configuredDocsPath;

    private Path docsDir;
    private Path processedDir;
    private Path errorDir;

    @Autowired
    private FileValidatorService fileValidatorService;
    @Autowired
    private DocumentSplitterService docsSplitService;
    @Autowired
    private PageIngestionService pageIngestionService;

    // Ensure docs, processed, and error directories exist on application startup
    @PostConstruct
    public void init()
    {
        Path path = Paths.get(configuredDocsPath);

        // Resilient resolution: handles running from project root or submodule directory
        if (!Files.exists(path))
        {
            if (Files.exists(Paths.get("ai-service").resolve(configuredDocsPath)))
            {
                path = Paths.get("ai-service").resolve(configuredDocsPath);
            }
            else if (configuredDocsPath.startsWith("ai-service/") && Files.exists(Paths.get(configuredDocsPath.substring("ai-service/".length()))))
            {
                path = Paths.get(configuredDocsPath.substring("ai-service/".length()));
            }
        }

        this.docsDir = path.toAbsolutePath().normalize();
        this.processedDir = this.docsDir.resolve("processed");
        this.errorDir = this.docsDir.resolve("error");

        log.info("FileWatcherService watching directory: [{}]", this.docsDir);
        createDirectoriesIfNotExist(docsDir, processedDir, errorDir);
    }

    // Periodically polls docs/ directory every 5 seconds for new files
    @Scheduled(fixedDelay = 5000)
    public void pollDocsDirectory()
    {
        log.warn("file watcher is running!");
        if (docsDir == null || !Files.exists(docsDir))
        {
            return;
        }

        try (Stream<Path> stream = Files.list(docsDir))
        {
            // Filter only regular files directly under docs/ (ignoring subdirectories like processed/ and error/
            List<Path> pendingFiles = stream
                    .filter(Files::isRegularFile)
                    .toList();

            if (pendingFiles.isEmpty())
            {
                return;
            }

            log.info("found {} pending file(s) in docs directory: [{}]", pendingFiles.size(), docsDir);

            // Process pending files sequentially
            for (Path file : pendingFiles)
            {
                processSingleFile(file);
            }
        }
        catch (IOException e)
        {
            log.error("error reading docs directory: {}", e.getMessage(), e);
        }
    }

    // Handles validation, page splitting, ingestion, and archiving for a single file
    private void processSingleFile(Path filePath)
    {
        String fileName = filePath.getFileName().toString();
        log.info("processing file: [{}]", fileName);

        // 1. Check if the file is still being copied or locked by another process
        if (!fileValidatorService.isFileReadyForProcessing(filePath))
        {
            log.info("file [{}] is not ready yet (still writing or locked), skipping this cycle", fileName);
            return;
        }

        // 2. Validate PDF format and magic bytes
        if (!fileValidatorService.isValidPdf(filePath))
        {
            fileValidatorService.moveToErrorDir(filePath, errorDir, "invalid PDF format or corrupted magic bytes");
            return;
        }

        long startTime = System.currentTimeMillis();
        try
        {
            // 3. Extract bike model and split PDF page-by-page into document objects
            String bikeModel = docsSplitService.extractBikeModel(filePath);
            List<Document> pages = docsSplitService.extractPages(filePath, bikeModel);

            // 4. Sequentially chunk, embed, and ingest pages into vector store
            pageIngestionService.ingestPages(pages);

            // 5. Move original file to processed/ directory upon completion
            archiveFile(filePath, processedDir);
            long durationMs = System.currentTimeMillis() - startTime;
            double durationSec = durationMs / 1000.0;
            log.info("successfully ingested and archived file [{}] for model [{}] in {} ms ({} seconds)",
                    fileName, bikeModel, durationMs, String.format("%.2f", durationSec));
        }
        catch (Exception e)
        {
            log.error("failed to process file [{}]: {}", fileName, e.getMessage(), e);
            fileValidatorService.moveToErrorDir(filePath, errorDir, e.getMessage());
        }
    }

    // Moves file to target directory with a timestamp prefix to prevent name collisions
    private void archiveFile(Path source, Path targetDir)
    {
        try
        {
            Path target = targetDir.resolve(System.currentTimeMillis() + "_" + source.getFileName().toString());
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
        catch (IOException e)
        {
            log.error("failed to move file [{}] to processed directory: {}", source.getFileName(), e.getMessage());
        }
    }

    // Creates directories if they do not already exist
    private void createDirectoriesIfNotExist(Path... dirs)
    {
        for (Path dir : dirs)
        {
            try
            {
                if (!Files.exists(dir))
                {
                    Files.createDirectories(dir);
                }
            }
            catch (IOException e)
            {
                log.error("failed to create directory [{}]: {}", dir, e.getMessage());
            }
        }
    }
}
