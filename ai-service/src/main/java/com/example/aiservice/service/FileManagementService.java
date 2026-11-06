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
    @Value("{app.docs-dir:ai-service/src/main/resource/docs}")
    private String configuredPath;
    private Path docsDir;
    private Path processedDir;

//    magic bytes for format validation
    private static final byte[] PDF_MAGIC = new byte[]{0x25,0x50,0x46};
    private static final byte[] DOCX_MAGIC = new byte[]{0x50,0x48,0x03,0x04};
    private static final byte[] DOC_MAGIC = new byte[]{(byte) 0xD0, (byte) 0xCF,0x11, (byte) 0xE0};
    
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
        createDir(docsDir,processedDir);
        log.warn("initialized paths docs path: [{}]\nprocessed docs path: [{}]",docsDir,processedDir);
    }

//    file validation method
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

//    folder management (save to docs, move to processed and delete on error)
//    save incoming files to resource/docs
    public Path saveToDocs(MultipartFile file) throws IOException
    {
        String filename = file.getOriginalFilename().toLowerCase();
        Path target = docsDir.resolve(filename);
        Files.copy(file.getInputStream(),target, StandardCopyOption.REPLACE_EXISTING);
        log.warn("file saved to docs directory [{}]",filename);
        return target;
    }

    public void archiveToProcessed(Path sourcePath)
    {
        try
        {
            Path targetPath = processedDir.resolve(sourcePath.getFileName());
            Files.move(sourcePath,targetPath,StandardCopyOption.REPLACE_EXISTING);
            log.warn("file moved to processed directory [{}]",sourcePath.getFileName());
        }
        catch (IOException e)
        {
            log.error("failed to archive file [{}]: {}", sourcePath.getFileName(), e.getMessage());
        }
    }

    public void deleteOnError(Path path)
    {
        try
        {
            if(path != null && Files.exists(path))
            {
                Files.delete(path);
            }
        }
        catch (Exception e)
        {
            log.error("failed to delete file [{}]: {}",path.getFileName(),e.getMessage());
        }
    }

//    helper methods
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

    private boolean isTextContent(byte[] header, int bytesRead)
    {
        for(int i=0;i<bytesRead;i++)
        {
            byte b = header[i];
//            plain text check - printable ASCII, common whitespace or UTF-8
            if(b < 0x09 || (b > 0x0D && b < 0x20 && b != 0x1B))
            {
                return false;
            }
        }
        return true;
    }
}
