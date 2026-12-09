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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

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
        String email = normalizeRequired(loggedInEmail, "email");
        return bikeRepository.findByUser(email)
                .stream()
                .map(bike -> modelMapper.map(bike, BikeRequest.class))
                .toList();
    }

    public Bike saveBike(String loggedInEmail, BikeRequest bikeRequest)
    {
        if (bikeRequest == null)
        {
            throw new BusinessContextException("bike request is required");
        }
        String email = normalizeRequired(loggedInEmail, "email");
        String brand = normalizeRequired(bikeRequest.getBrand(), "brand");
        String model = normalizeRequired(bikeRequest.getModel(), "model");

        if (!userRepository.existsByEmail(email))
        {
            throw new BusinessContextException("user does not exists");
        }
        if (bikeRepository.existsByBrandIgnoreCaseAndModelIgnoreCaseAndUser(brand, model, email))
        {
            throw new ResourceAlreadyExistsException("bike already registered for this user");
        }
        if (bikeRepository.countBikesByUser(email) >= 3)
        {
            throw new BusinessContextException("you cannot have more models added than specified limit");
        }
        Bike bike = Bike.builder()
                .brand(brand)
                .model(model)
                .user(email)
                .build();
        try
        {
            return bikeRepository.save(bike);
        }
        catch (DuplicateKeyException ex)
        {
            throw new ResourceAlreadyExistsException("bike already registered for this user");
        }
    }

    public Bike getUserBike(String email, String brand, String model)
    {
        String normalizedEmail = normalizeRequired(email, "email");
        String normalizedBrand = normalizeRequired(brand, "brand");
        String normalizedModel = normalizeRequired(model, "model");

        return bikeRepository.findByBrandIgnoreCaseAndModelIgnoreCaseAndUser(normalizedBrand, normalizedModel, normalizedEmail)
                .orElseThrow(() -> new ResourceNotFoundException("bike", "model", normalizedModel));
    }

    public void deleteBike(String loggedInEmail, BikeRequest bikeRequest)
    {
        if (bikeRequest == null)
        {
            throw new BusinessContextException("bike request is required");
        }
        String email = normalizeRequired(loggedInEmail, "email");
        String brand = normalizeRequired(bikeRequest.getBrand(), "brand");
        String model = normalizeRequired(bikeRequest.getModel(), "model");

        Bike bike = bikeRepository.findByBrandIgnoreCaseAndModelIgnoreCaseAndUser(brand, model, email)
                .orElseThrow(() -> new ResourceNotFoundException("bike", "model", model));
        bikeRepository.delete(bike);
    }

    private String normalizeRequired(String value, String fieldName)
    {
        if (value == null || value.trim().isEmpty())
        {
            throw new BusinessContextException(fieldName + " is required");
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }
}
