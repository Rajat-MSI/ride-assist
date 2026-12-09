package com.example.userservice.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "bike")
@CompoundIndex(name = "user_brand_model_idx", def = "{'user': 1, 'brand': 1, 'model': 1}", unique = true)
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class Bike
{
    @Id
    private String id;
    private String brand;
    private String model;
    private String user;
}
