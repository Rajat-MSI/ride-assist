package com.example.aiservice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.ai.document.Document;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

@Service
@Slf4j
public class DocumentSplitterService
{
//    extracts bike model from the filename
    public String extractBikeModel(Path filePath)
    {
        String filename = filePath.getFileName().toString();
//        remove extension
        String withoutExtension = filename.replaceFirst("(?i)\\.pdf$", "");
//        split by delimiter (_,-,space) and take first segment as bikeModel
        String[] parts = withoutExtension.split("[_\\-\\s]");
        String bikeModel = parts[0].trim().toLowerCase();
        log.info("extracted bike model [{}] from file [{}]",bikeModel, filename);
        return bikeModel;
    }

//    extracts pdf page by page into independent document objects
    public List<Document> extractPages(Path filePath, String bikeModel)
    {
        log.info("reading PDF pages for file: {}",filePath.getFileName());
        var resource = new FileSystemResource(filePath.toFile());
//        configure spring ai page pdf document reader
        PdfDocumentReaderConfig config = PdfDocumentReaderConfig.builder()
                .withPageTopMargin(0)
                .withPageBottomMargin(0)
                .build();
        PagePdfDocumentReader reader = new PagePdfDocumentReader(resource, config);

        List<Document> pageDocuments = reader.get();
        for(int i=0;i<pageDocuments.size();i++)
        {
            Document doc = pageDocuments.get(i);
            doc.getMetadata().put("bike-model",bikeModel);
            doc.getMetadata().put("source-file-name",filePath.getFileName().toString());
            doc.getMetadata().putIfAbsent("page-number",i+1);
        }
        log.info("successfully extracted {} independent pages for model [{}]",pageDocuments.size(),bikeModel);
        return pageDocuments;

    }

}
