package com.example.userservice.service;

import com.example.commonexecptionhandler.exception.ResourceAlreadyExistsException;
import com.example.commonexecptionhandler.exception.ResourceNotFoundException;
import com.example.userservice.dto.UserRequest;
import com.example.userservice.dto.UserResponse;
import com.example.userservice.model.User;
import com.example.userservice.model.UserRole;
import com.example.userservice.repository.UserRepository;
import org.modelmapper.ModelMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class UserService
{
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ModelMapper modelMapper;

    public List<UserResponse> fetchUser()
    {
        return userRepository.findAll()
                .stream()
                .map(user -> modelMapper.map(user, UserResponse.class))
                .toList();
    }

    public UserResponse saveUser(UserRequest userRequest)
    {
        if(userRepository.existsByPhone(userRequest.getPhone()))
        {
            throw new ResourceAlreadyExistsException("user already exists");
        }

        var user = User.builder()
                .firstname(userRequest.getFirstname())
                .lastname(userRequest.getLastname())
                .phone(userRequest.getPhone())
                .password(userRequest.getPassword())
                .role(UserRole.USER)
                .build();

        var savedUser= userRepository.save(user);
        return modelMapper.map(savedUser,UserResponse.class);
    }

    public UserResponse getUser(String phone)
    {
        if(!userRepository.existsByPhone(phone))
        {
            throw new ResourceNotFoundException("user","phone",phone);
        }
        var user = userRepository.findByPhone(phone);
        return modelMapper.map(user, UserResponse.class);
    }

    public UserResponse updateUser(UserRequest userRequest)
    {
        if(!userRepository.existsByPhone(userRequest.getPhone()))
        {
            throw new ResourceNotFoundException("user","phone", userRequest.getPhone());
        }
        var user = userRepository.findByPhone(userRequest.getPhone());
        user.setFirstname(userRequest.getFirstname());
        user.setLastname(userRequest.getLastname());
        var savedUser = userRepository.save(user);
        return modelMapper.map(savedUser, UserResponse.class);
    }
}
