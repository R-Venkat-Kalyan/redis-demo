package com.caching.redis_demo.dto;

import java.time.LocalDateTime;
import java.util.Map;

public record ApiError(
        LocalDateTime timeStamp,
        int statusCode,
        String error,
        String message,
        String path,
        Map<String, String> detail

)
{}
