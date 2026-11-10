package com.example.aiservice.service;

import com.example.aiservice.entity.Doc;
import com.example.aiservice.entity.DocStatus;
import com.example.aiservice.repository.DocRepository;
import com.example.commonexecptionhandler.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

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
        return docRepository.findAllByDocStatus(DocStatus.valueOf(status));
    }
}
