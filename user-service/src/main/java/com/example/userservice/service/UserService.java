package com.example.userservice.service;

import com.example.commonexecptionhandler.exception.BusinessContextException;
import com.example.commonexecptionhandler.exception.ResourceNotFoundException;
import com.example.userservice.dto.UserRequest;
import com.example.userservice.dto.UserResponse;
import com.example.userservice.model.User;
import com.example.userservice.repository.UserRepository;
import org.modelmapper.ModelMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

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

    public UserResponse getUser(String email)
    {
        if (email == null || email.trim().isEmpty())
        {
            throw new BusinessContextException("email is required");
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ResourceNotFoundException("user", "email", normalizedEmail));
        return modelMapper.map(user, UserResponse.class);
    }

    public UserResponse updateUser(UserRequest userRequest)
    {
        if (userRequest == null)
        {
            throw new BusinessContextException("user request is required");
        }

        User user = null;
        if (userRequest.getEmail() != null && !userRequest.getEmail().trim().isEmpty())
        {
            String normalizedEmail = userRequest.getEmail().trim().toLowerCase(Locale.ROOT);
            user = userRepository.findByEmail(normalizedEmail)
                    .orElseThrow(() -> new ResourceNotFoundException("user", "email", normalizedEmail));
        }
        else if (userRequest.getPhone() != null && !userRequest.getPhone().trim().isEmpty())
        {
            String normalizedPhone = userRequest.getPhone().trim();
            user = userRepository.findByPhone(normalizedPhone);
            if (user == null)
            {
                throw new ResourceNotFoundException("user", "phone", normalizedPhone);
            }
        }
        else
        {
            throw new BusinessContextException("email is required");
        }

        if (userRequest.getFirstname() != null)
        {
            user.setFirstname(userRequest.getFirstname().trim());
        }
        if (userRequest.getLastname() != null)
        {
            user.setLastname(userRequest.getLastname().trim());
        }
        var savedUser = userRepository.save(user);
        return modelMapper.map(savedUser, UserResponse.class);
    }
}
