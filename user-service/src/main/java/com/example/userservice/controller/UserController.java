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
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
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

    // Step 1: Send OTP to email (unified trigger for both new user registration and existing user login)
    @PostMapping("/auth/send-otp")
    public ResponseEntity<?> sendPhoneOtp(@RequestBody EmailOtpRequest otpRequest)
    {
        return ResponseEntity.ok(userAuthService.sendOtp(otpRequest));
    }

    // Step 2: Verify OTP and authenticate
    // - New User: Auto-registers, assigns USER role, returns JWT (isNewUser = true)
    // - Existing User: Validates OTP, returns JWT (isNewUser = false)
    @PostMapping("/auth/verify-otp")
    public ResponseEntity<?> verifyOtp(@RequestBody VerifyOtpRequest otpRequest)
    {
        return ResponseEntity.ok(userAuthService.verifyOtp(otpRequest));
    }

    // Exchange a valid REFRESH token for a new access & refresh token pair
    @PostMapping("/auth/refresh")
    public ResponseEntity<AuthResponse> refreshToken(@RequestBody RefreshTokenRequest refreshRequest)
    {
        return ResponseEntity.ok(userAuthService.refreshToken(refreshRequest));
    }

    // Account Recovery Step 1: Send OTP to registered recovery email
    @PostMapping("/auth/recover/send-otp")
    public ResponseEntity<?> sendRecoveryOtp(@RequestBody EmailOtpRequest otpRequest)
    {
        return ResponseEntity.ok(userAuthService.sendRecoveryOtp(otpRequest));
    }

    // Account Recovery Step 2: Verify email OTP and update phone number in MongoDB
    @PostMapping("/auth/recover")
    public ResponseEntity<?> recoverAccount(@RequestBody RecoverAccountRequest accountRequest)
    {
        userAuthService.recoverAccount(accountRequest);
        return ResponseEntity.ok(new MessageResponse("account recovered, please login with your new number", true));
    }

    // ==========================================
    // User APIs
    // Note: User registration is handled via /auth/verify-otp
    // ==========================================
    @GetMapping
    public ResponseEntity<List<UserResponse>> fetchUser(
            @RequestHeader(value = "X-User-Role", required = false) String userRole)
    {
        requireAdminRole(userRole);
        return ResponseEntity.ok(userService.fetchUser());
    }

    @GetMapping("/{email}")
    public ResponseEntity<UserResponse> getUser(
            @RequestHeader(value = "X-User-Role", required = false) String userRole,
            @PathVariable String email)
    {
        requireAdminRole(userRole);
        return ResponseEntity.ok(userService.getUser(email));
    }

    @PutMapping("/profile")
    public ResponseEntity<UserResponse> updateProfile(
            @RequestHeader("X-User-Email") String loggedInEmail,
            @RequestBody UserRequest userRequest)
    {
        if (userRequest == null)
        {
            userRequest = new UserRequest();
        }
        userRequest.setEmail(loggedInEmail);
        return ResponseEntity.ok(userService.updateUser(userRequest));
    }

    private void requireAdminRole(String userRole)
    {
        boolean isAdmin = userRole != null && Arrays.stream(userRole.split(","))
                .map(String::trim)
                .anyMatch("ROLE_ADMIN"::equalsIgnoreCase);
        if (!isAdmin)
        {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin role required");
        }
    }

    // ==========================================
    // Bike APIs
    // ==========================================
    @GetMapping("/bikes")
    public ResponseEntity<List<BikeRequest>> fetchBike(@RequestHeader("X-User-Email") String loggedInEmail)
    {
        return ResponseEntity.ok(bikeService.fetchBike(loggedInEmail));
    }

    @PostMapping("/bikes")
    public ResponseEntity<Bike> saveBike(@RequestHeader("X-User-Email") String loggedInEmail,
                                         @RequestBody BikeRequest bikeRequest)
    {
        return ResponseEntity.ok(bikeService.saveBike(loggedInEmail, bikeRequest));
    }

    @GetMapping("/bikes/search")
    public ResponseEntity<Bike> getUserBike(@RequestHeader("X-User-Email") String loggedInEmail,
            @RequestParam String brand, @RequestParam String model)
    {
        return ResponseEntity.ok(bikeService.getUserBike(loggedInEmail, brand, model));
    }

    @DeleteMapping("/bikes")
    public ResponseEntity<MessageResponse> deleteBike(@RequestHeader("X-User-Email") String loggedInEmail, @RequestBody BikeRequest bikeRequest)
    {
        bikeService.deleteBike(loggedInEmail, bikeRequest);
        return new ResponseEntity<>(new MessageResponse("bike model has been deleted", true), HttpStatus.OK);
    }
}
