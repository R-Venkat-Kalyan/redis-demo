package com.caching.redis_demo.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ProductResponse(
        String productId,
        String name,
        String description,
        String category,
        BigDecimal price,
        int availableQuantity,
        LocalDateTime updatedAt
)
{}
