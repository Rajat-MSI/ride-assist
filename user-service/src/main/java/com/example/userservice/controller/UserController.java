package com.example.userservice.controller;

import com.example.userservice.dto.BikeRequest;
import com.example.userservice.dto.MessageResponse;
import com.example.userservice.dto.UserRequest;
import com.example.userservice.dto.UserResponse;
import com.example.userservice.model.Bike;
import com.example.userservice.service.BikeService;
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

//    user api
    @GetMapping
    public ResponseEntity<List<UserResponse>> fetchUser()
    {
        return ResponseEntity.ok(userService.fetchUser());
    }

    @PostMapping
    public ResponseEntity<UserResponse> saveUser(@RequestBody UserRequest userRequest)
    {
        return ResponseEntity.ok(userService.saveUser(userRequest));
    }

    @GetMapping("/{phone}")
    public ResponseEntity<UserResponse> getUser(@PathVariable String phone)
    {
        return ResponseEntity.ok(userService.getUser(phone));
    }

    @PutMapping
    public ResponseEntity<UserResponse> updateUser(@RequestBody UserRequest userRequest)
    {
        return ResponseEntity.ok(userService.updateUser(userRequest));
    }

//    bike api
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
    public ResponseEntity<Bike> getUserBike(@RequestParam String model, @RequestParam String phone)
    {
        return ResponseEntity.ok(bikeService.getUserBike(model, phone));
    }

    @DeleteMapping("/bikes")
    public ResponseEntity<MessageResponse> deleteBike(@RequestBody BikeRequest bikeRequest)
    {
        bikeService.deleteBike(bikeRequest);
        return new ResponseEntity<>(new MessageResponse("bike model has been deleted", true),HttpStatus.OK);
    }

}
