package com.example.userservice.repository;

import com.example.userservice.model.Bike;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface BikeRepository extends MongoRepository<Bike, String>
{
    Bike findByModelAndUser(String model, String user);

    Long countBikesByUser(String email);

    List<Bike> findByUser(String email);

    boolean existsByBrandIgnoreCaseAndModelIgnoreCaseAndUser(String brand, String model, String user);

    Optional<Bike> findByBrandIgnoreCaseAndModelIgnoreCaseAndUser(String brand, String model, String user);
}
