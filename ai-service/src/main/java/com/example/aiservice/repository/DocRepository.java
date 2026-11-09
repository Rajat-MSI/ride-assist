package com.example.aiservice.repository;

import com.example.aiservice.entity.Doc;
import com.example.aiservice.entity.DocStatus;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DocRepository extends MongoRepository<Doc,String>
{

    List<Doc> findAllByDocStatus(DocStatus docStatus);
}
