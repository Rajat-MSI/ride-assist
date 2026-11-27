package com.example.userservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.exception.ResourceAlreadyExistsException;
import com.example.commonexecptionhandler.exception.ResourceNotFoundException;
import com.example.userservice.dto.BikeRequest;
import com.example.userservice.model.Bike;
import com.example.userservice.repository.BikeRepository;
import com.example.userservice.repository.UserRepository;
import org.modelmapper.ModelMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class BikeService
{
    @Autowired
    private BikeRepository bikeRepository;
    @Autowired
    private ModelMapper modelMapper;
    @Autowired
    private UserRepository userRepository;

    public List<BikeRequest> fetchBike(String loggedInEmail)
    {
        String email = loggedInEmail.trim().toLowerCase();
        return bikeRepository.findByUser(email)
                .stream()
                .map(bike -> modelMapper.map(bike, BikeRequest.class))
                .toList();
    }

    public Bike saveBike(String loggedInEmail, BikeRequest bikeRequest)
    {
        String email = loggedInEmail.trim().toLowerCase();
        String brand = bikeRequest.getBrand().trim().toLowerCase();
        String model = bikeRequest.getModel().trim().toLowerCase();

        if(!userRepository.existsByEmail(email))
        {
            throw new BusinessContextException("user does not exists");
        }
        if(bikeRepository.existsByBrandAndModelIgnoreCaseAndUser(brand, model, email))
        {
            throw new ResourceAlreadyExistsException("bike already registered for this user");
        }
        if(bikeRepository.countBikesByUser(email) >= 3)
        {
            throw new BusinessContextException("you cannot have more models added than specified limit ");
        }
        Bike bike = Bike.builder()
                .brand(brand)
                .model(model)
                .user(email)
                .build();
        return bikeRepository.save(bike);
    }

    public Bike getUserBike(String email, String brand, String model)
    {
        String normalizedEmail = email.trim().toLowerCase();
        String normalizedBrand = brand.trim().toLowerCase();
        String normalizedModel = model.trim().toLowerCase();

        if (!bikeRepository.existsByBrandAndModelIgnoreCaseAndUser(normalizedBrand, normalizedModel, normalizedEmail))
        {
            throw new ResourceNotFoundException(
                    "bike", "model", model);
        }
        return bikeRepository.findByBrandAndModelAndUser(normalizedBrand, normalizedModel, normalizedEmail);
    }

    public void deleteBike(String loggedInEmail, BikeRequest bikeRequest)
    {
        String email = loggedInEmail.trim().toLowerCase();
        String brand = bikeRequest.getBrand().trim().toLowerCase();
        String model = bikeRequest.getModel().trim().toLowerCase();

        if(!bikeRepository.existsByBrandAndModelIgnoreCaseAndUser(brand, model, email))
        {
            throw new ResourceNotFoundException(
                    "bike", "model", model);
        }
        Bike bike = bikeRepository.findByBrandAndModelAndUser(brand, model, email);
        bikeRepository.delete(bike);
    }
}
