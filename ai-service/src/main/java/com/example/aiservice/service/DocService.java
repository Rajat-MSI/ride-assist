package com.example.aiservice.service;

import com.example.aiservice.entity.Doc;
import com.example.aiservice.entity.DocStatus;
import com.example.aiservice.repository.DocRepository;
import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Service
public class DocService
{
    @Autowired
    private DocRepository docRepository;

    public Doc save(Doc doc)
    {
        return docRepository.save(doc);
    }

    public Doc getDocumentById(String id)
    {
        return docRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("document","id",id));
    }

    public List<Doc> fetchDocument()
    {
        return docRepository.findAll();
    }

    public List<Doc> fetchDocumentByStatus(String status)
    {
        if (status == null || status.isBlank())
        {
            throw new BusinessContextException("Document status cannot be null or blank");
        }
        try
        {
            DocStatus docStatus = DocStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
            return docRepository.findAllByDocStatus(docStatus);
        }
        catch (IllegalArgumentException e)
        {
            throw new BusinessContextException("Invalid document status: " + status);
        }
    }
}
