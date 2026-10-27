package com.example.aiservice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class FileValidatorService
{
    private static final byte[] PDF_MAGIC_BYTES = new byte[]{
            0x25,0x50,0x44,0x46
    }; //%PDF

    public boolean isValidPdf(Path filePath)
    {
        String filename = filePath.getFileName().toString().toLowerCase();
        if(!filename.endsWith(".pdf"))
        {
//            not pdf
            return false;
        }
        try(InputStream iStream = Files.newInputStream(filePath))
        {
            byte[] header = new byte[4];
            int read = iStream.read(header);
            if(read < 4)
            {
                return false;
            }
            for(int i=0;i<4;i++)
            {
                if(header[i] != PDF_MAGIC_BYTES[i])
                {
//                    invalid magic bytes
                    return false;
                }
            }
            return true;
        } catch (IOException e)
        {
            //failed to read file header
            throw new RuntimeException(e);
        }
    }

    public boolean isFileReadyForProcessing(Path filePath)
    {
        try
        {
//            file stability check
            long initialSize = Files.size(filePath);
            TimeUnit.MILLISECONDS.sleep(500);
            long finalSize = Files.size(filePath);
            if(initialSize != finalSize || initialSize == 0)
            {
//                file is still being coped skipping the file
                return false;
            }

//            channel lock check to ensure OS write handle is closed
            try(FileChannel channel = FileChannel.open(filePath, StandardOpenOption.READ))
            {
                return true;
            }
            catch (IOException e)
            {
//                file is currently locked by another process
                return false;
            }
        }
        catch (IOException e)
        {
            log.warn("cannot access file [{}]: {}",filePath.getFileName(), e.getMessage());
            return false;
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            return false;
        }
    }

//    move invalid or corrupt file to docs/error
    public void handleCorruptFiles(Path filePath, Path errorDir, String reason)
    {
        try
        {
            if(!Files.exists(errorDir))
            {
                Files.createDirectories(errorDir);
            }
            Path target = errorDir.resolve(System.currentTimeMillis() + "_" + filePath.getFileName().toString());
            Files.move(filePath,target, StandardCopyOption.REPLACE_EXISTING);
            log.warn("file [{}] moved to error directory: {}", filePath.getFileName(), reason);
        } catch (IOException e)
        {
            log.error("failed to move [{}] to error directory: {}", filePath.getFileName(),e.getMessage());
        }
    }
}
