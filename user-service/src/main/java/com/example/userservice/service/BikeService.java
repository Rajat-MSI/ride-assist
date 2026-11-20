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

    public List<BikeRequest> fetchBike(String email)
    {
        return bikeRepository.findByUser(email)
                .stream()
                .map(bike -> modelMapper.map(bike, BikeRequest.class))
                .toList();
    }

    public Bike saveBike(BikeRequest bikeRequest)
    {
        bikeRequest.setModel(bikeRequest.getModel().toLowerCase());
        bikeRequest.setBrand(bikeRequest.getBrand().toLowerCase());
        bikeRequest.setUser(bikeRequest.getUser());

        if(!userRepository.existsByEmail(bikeRequest.getUser()))
        {
            throw new BusinessContextException("user does not exists");
        }
        if(bikeRepository.existsByBrandAndModelIgnoreCaseAndUser(bikeRequest.getBrand(),bikeRequest.getModel(),
                bikeRequest.getUser()))
        {
            throw new ResourceAlreadyExistsException("bike already registered for this user");
        }
        if(bikeRepository.countBikesByUser(bikeRequest.getUser()) > 3)
        {
            throw new BusinessContextException("You cannot have more models added than specified limit ");
        }
        var bike = modelMapper.map(bikeRequest, Bike.class);
        return bikeRepository.save(bike);
    }

    public Bike getUserBike(String brand, String model, String email)
    {
        if (!bikeRepository.existsByBrandAndModelIgnoreCaseAndUser(brand,model, email))
        {
            throw new ResourceNotFoundException(
                    "bike", "model", model);
        }
        return bikeRepository.findByModelAndUser(model.toLowerCase(), email);
    }

    public void deleteBike(BikeRequest bikeRequest)
    {
        bikeRequest.setModel(bikeRequest.getModel().toLowerCase());
        if(!userRepository.existsByEmail(bikeRequest.getUser()))
        {
            throw new BusinessContextException("user does not exists");
        }
        if(!bikeRepository.existsByBrandAndModelIgnoreCaseAndUser(bikeRequest.getBrand(),
                bikeRequest.getModel(), bikeRequest.getUser()))
        {
            throw new ResourceNotFoundException(
                    "bike", "model", bikeRequest.getModel());
        }
        Bike bike = bikeRepository.findByBrandAndModelAndUser(bikeRequest.getBrand(), bikeRequest.getModel(), bikeRequest.getUser());
        bikeRepository.delete(bike);
    }
}
