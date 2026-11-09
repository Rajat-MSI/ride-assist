package com.example.aiservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

@Slf4j
@Service
public class FileManagementService
{
    @Value("${app.docs-dir:ai-service/src/main/resources/docs}")
    private String configuredPath;
    private Path docsDir;
    private Path processedDir;
    private Path failedDir;

    private static final byte[] PDF_MAGIC = new byte[]{0x25, 0x50, 0x44, 0x46};
    private static final byte[] DOCX_MAGIC = new byte[]{0x50,0x4B,0x03,0x04};
    private static final byte[] DOC_MAGIC = new byte[]{(byte) 0xD0, (byte) 0xCF,0x11, (byte) 0xE0};

//    method for configuring path till ai-service and initializing all the processed and failed directories paths
    @PostConstruct
    public void init()
    {
        Path path = Paths.get(configuredPath);
        if(!Files.exists(path))
        {
            Path aiServicePath = Paths.get("ai-service");
            if(Files.exists(aiServicePath.resolve(configuredPath)))
            {
                path = aiServicePath.resolve(configuredPath);
            }
            else if(configuredPath.startsWith("ai-service/") && Files.exists(Paths.get(configuredPath.substring("ai-service/".length()))))
            {
                path = Paths.get(configuredPath.substring("ai-service/".length()));
            }
        }
        this.docsDir = path.toAbsolutePath().normalize();
        this.processedDir = this.docsDir.resolve("processed");
        this.failedDir = this.docsDir.resolve("failed");
        createDir(docsDir, processedDir, failedDir);
        log.warn("initialized paths docs path: [{}]\nprocessed docs path: [{}]\nfailed docs path: [{}]", docsDir, processedDir, failedDir);
    }


//    method to validate the attached document for pdf,txt,doc and docx
    public boolean isValidDocument(MultipartFile file)
    {
        if(file == null || file.isEmpty() || file.getOriginalFilename() == null)
        {
            return false;
        }

        String filename = file.getOriginalFilename().toLowerCase();

        try(InputStream is = file.getInputStream())
        {
             byte[] header = new byte[4];
             int readBytes = is.read(header);

             if(filename.endsWith(".pdf"))
             {
                 return readBytes >= 4 && matchesBytes(header,PDF_MAGIC);
             }
            if(filename.endsWith(".docx"))
            {
                return readBytes >= 4 && matchesBytes(header,DOCX_MAGIC);
            }
            if(filename.endsWith(".doc"))
            {
                return readBytes >= 4 && matchesBytes(header,DOC_MAGIC);
            }
            if(filename.endsWith(".txt"))
            {
                return isTextContent(header,readBytes);
            }
            return false;
        }
        catch (IOException e)
        {
            log.error("failed to read header of file [{}]: {}\ninvalid file",filename,e.getMessage());
            return false;
        }
    }

    // method to save the document to doc directory for processing
    public Path saveToDocs(MultipartFile file) throws IOException
    {
        String filename = file.getOriginalFilename().toLowerCase();
        Path target = docsDir.resolve(filename);
        Files.copy(file.getInputStream(),target, StandardCopyOption.REPLACE_EXISTING);
        log.warn("file saved to docs directory [{}]",filename);
        return target;
    }

    // method to move the processed file to processed directory
    public Path archiveToProcessed(Path sourcePath)
    {
        Path targetPath = processedDir.resolve(sourcePath.getFileName());
        try
        {
            Files.move(sourcePath,targetPath,StandardCopyOption.REPLACE_EXISTING);
        }
        catch (Exception e)
        {
            log.error("failed to archive file [{}]: {}", sourcePath.getFileName(), e.getMessage());
        }
        log.warn("file moved to processed directory [{}]",sourcePath.getFileName());
        return targetPath;
    }

    // method to move the file to failed directory that got failed during processing
    public Path moveToFailed(Path sourcePath)
    {
        if (sourcePath != null && Files.exists(sourcePath))
        {
            Path targetPath = failedDir.resolve(sourcePath.getFileName());
            try
            {
                Files.move(sourcePath, targetPath, StandardCopyOption.REPLACE_EXISTING);

            }
            catch (IOException e)
            {
                log.error("failed to move file [{}] to failed directory: {}", sourcePath.getFileName(), e.getMessage());
            }
            log.warn("file moved to failed directory [{}]", sourcePath.getFileName());
        }
        return sourcePath;
    }

    // if directories docs, failed and processed does not exist this method will create during class initialization
    private void createDir(Path... dirs)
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
                log.error("failed to create required directory: [{}]", Arrays.stream(dirs).toList());
                throw new BusinessContextException("failed to create required directory");
            }
        }
    }

//    this method compares the extension byte of documents
    private boolean matchesBytes(byte[] target,byte[] expected)
    {
        for(int i=0;i<expected.length;i++)
        {
            if(target[i] != expected[i])
            {
                return false;
            }
        }
        return true;
    }

//    this method validate that document is a text file
    private boolean isTextContent(byte[] header, int bytesRead)
    {
        for(int i=0;i<bytesRead;i++)
        {
            byte b = header[i];
            if(b < 0x09 || (b > 0x0D && b < 0x20 && b != 0x1B))
            {
                return false;
            }
        }
        return true;
    }
}
