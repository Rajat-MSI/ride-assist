package com.example.aiservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.exception.NameParsingException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

@Slf4j
@Service
public class IngestionService
{
    @Autowired
    private FileManagementService fmService;
    @Autowired
    private VectorStore vectorStore;
    @Autowired
    private TokenTextSplitter tSplitter;

    public void ingestDocument(MultipartFile file)
    {
        Path ingestedFilePath;
        if(!fmService.isValidDocument(file))
        {
            log.error("invalid or unsupported file format [{}]: ",file.getOriginalFilename());
            throw new BusinessContextException("invalid document format");
        }
        try
        {
            String[] parts = getParts(file);

            String brand = parts[0].replace("-"," ").trim().toLowerCase();
            String model = parts[1].replace("-"," ").trim().toLowerCase();

            Path savePath = fmService.saveToDocs(file);
            List<Document> documentList = loadDocuments(savePath);
            List<Document> chunks = tSplitter.apply(documentList);
            if(chunks.isEmpty())
            {
                throw new BusinessContextException("no extractable text content");
            }

            int pageNumber = 0;
            for(Document chunk : chunks)
            {
                chunk.getMetadata().put("brand",brand);
                chunk.getMetadata().put("model",model);
                chunk.getMetadata().put("source",savePath.getFileName().toString());
                chunk.getMetadata().put("page-number",pageNumber + 1);
            }
            vectorStore.add(chunks);

            fmService.archiveToProcessed(savePath);
            ingestedFilePath = savePath;

        }
        catch (IOException e)
        {
            log.error("error occurred while [{}] ingestion: {}",file.getOriginalFilename(),e.getMessage());
            if(ingestedFilePath != null)
            {
                fmService.deleteOnError(ingestedFilePath);
            }
        }
    }

    private static String @NonNull [] getParts(MultipartFile file)
    {
        String basename = file.getOriginalFilename()
                .substring(0, file.getOriginalFilename().lastIndexOf("."));
        String[] parts = basename.split("_",2);
        if(parts.length < 2 || parts[0].isBlank() || parts[1].isBlank())
        {

            throw new NameParsingException("invalid file name",List.of("provide correct naming convention",
                    "filename must follow 'brand_model.ext' convention",
                    "e.g: royal-enfield_hunter-350-dual-channel.pdf"));
        }
        return parts;
    }

    private List<Document> loadDocuments(Path path)
    {
        String filename = path.getFileName().toString().toLowerCase();
        var resource = new FileSystemResource(path.toFile());
        if(filename.endsWith(".pdf"))
        {
            var config = PdfDocumentReaderConfig.builder()
                    .withPageTopMargin(0)
                    .withPageBottomMargin(0)
                    .build();
            return new PagePdfDocumentReader(resource,config).get();
        }
        return new TikaDocumentReader(resource).get();
    }


}
