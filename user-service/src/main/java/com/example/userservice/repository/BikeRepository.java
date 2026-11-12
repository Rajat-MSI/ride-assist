
package com.example.userservice.repository;

import com.example.userservice.model.Bike;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Collection;
import java.util.List;

public interface BikeRepository extends MongoRepository<Bike, String>
{
    Bike findByModelAndUser(String model, String user);
    Long countBikesByUser(String phone);
    List<Bike> findByUser(String phone);
    boolean existsByBrandAndModelIgnoreCaseAndUser(String brand, String model, String user);

    Bike findByBrandAndModelAndUser(String brand, String model, String user);
}
