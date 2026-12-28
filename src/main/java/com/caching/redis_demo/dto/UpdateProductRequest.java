package com.caching.redis_demo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record UpdateProductRequest(

        @NotBlank
        String name,
        @NotBlank
        String description,
        @NotBlank
        String category,
        @NotNull
        @Positive
        BigDecimal price,
        @NotNull
        @Positive
        Integer availableQuantity
)
{}
