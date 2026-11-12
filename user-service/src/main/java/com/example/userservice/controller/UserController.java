package com.example.userservice.controller;

import com.example.userservice.dto.*;
import com.example.userservice.model.Bike;
import com.example.userservice.service.BikeService;
import com.example.userservice.service.UserAuthService;
import com.example.userservice.service.UserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/users")
public class UserController
{
    @Autowired
    private UserService userService;
    @Autowired
    private BikeService bikeService;
    @Autowired
    private UserAuthService userAuthService;

    // ==========================================
    // Auth APIs
    // ==========================================

    // Step 1: Send OTP to phone (unified trigger for both new user registration and existing user login)
    @PostMapping("/auth/send-otp")
    public ResponseEntity<?> sendPhoneOtp(@RequestBody PhoneOtpRequest otpRequest)
    {
        return ResponseEntity.ok(userAuthService.sendPhoneOtp(otpRequest));
    }

    // Step 2: Verify OTP and authenticate
    // - New User: Auto-registers in Keycloak + MongoDB, assigns RIDER role, returns JWT (isNewUser = true)
    // - Existing User: Validates OTP, authenticates against Keycloak, returns JWT (isNewUser = false)
    @PostMapping("/auth/verify-otp")
    public ResponseEntity<?> verifyOtp(@RequestBody VerifyOtpRequest otpRequest)
    {
        return ResponseEntity.ok(userAuthService.verifyOtp(otpRequest));
    }

    // Account Recovery Step 1: Send OTP to registered recovery email (used if phone number is lost/misplaced)
    @PostMapping("/auth/recover/send-otp")
    public ResponseEntity<?> sendRecoveryOtp(@RequestBody EmailOtpRequest otpRequest)
    {
        return ResponseEntity.ok(userAuthService.sendRecoveryOtp(otpRequest));
    }

    // Account Recovery Step 2: Verify email OTP and update phone number in Keycloak & MongoDB, returns fresh JWT
    @PostMapping("/auth/recover")
    public ResponseEntity<?> recoverAccount(@RequestBody RecoverAccountRequest accountRequest)
    {
        return ResponseEntity.ok(new MessageResponse("account recovered, please login with your new number",true));
    }

    // ==========================================
    // User APIs
    // Note: User registration is handled via /auth/verify-otp
    // ==========================================
    @GetMapping
    public ResponseEntity<List<UserResponse>> fetchUser()
    {
        return ResponseEntity.ok(userService.fetchUser());
    }

    @GetMapping("/{phone}")
    public ResponseEntity<UserResponse> getUser(@PathVariable String phone)
    {
        return ResponseEntity.ok(userService.getUser(phone));
    }

    // ==========================================
    // Bike APIs
    // ==========================================
    @GetMapping("/bikes/{phone}")
    public ResponseEntity<List<BikeRequest>> fetchBike(@PathVariable String phone)
    {
        return ResponseEntity.ok(bikeService.fetchBike(phone));
    }

    @PostMapping("/bikes")
    public ResponseEntity<Bike> saveBike(@RequestBody BikeRequest bikeRequest)
    {
        return ResponseEntity.ok(bikeService.saveBike(bikeRequest));
    }

    @GetMapping("/bikes")
    public ResponseEntity<Bike> getUserBike(@RequestParam String brand, @RequestParam String model, @RequestParam String phone)
    {
        return ResponseEntity.ok(bikeService.getUserBike(brand, model, phone));
    }

    @DeleteMapping("/bikes")
    public ResponseEntity<MessageResponse> deleteBike(@RequestBody BikeRequest bikeRequest)
    {
        bikeService.deleteBike(bikeRequest);
        return new ResponseEntity<>(new MessageResponse("bike model has been deleted", true), HttpStatus.OK);
    }
}
