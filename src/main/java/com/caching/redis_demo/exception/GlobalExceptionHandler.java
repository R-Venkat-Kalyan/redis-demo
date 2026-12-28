package com.caching.redis_demo.exception;

import com.caching.redis_demo.dto.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.LocalDateTime;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ProductNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(ProductNotFoundException ex, HttpServletRequest request){
        return buildResponse(
                HttpStatus.NOT_FOUND, ex.getMessage(),
                request.getRequestURI(), Map.of()
        );
    }

    @ExceptionHandler(ProductAlreadyExistsException.class)
    public ResponseEntity<ApiError> handleAlreadyExisting(ProductAlreadyExistsException ex, HttpServletRequest request){
        return buildResponse(HttpStatus.CONFLICT, ex.getMessage(), request.getRequestURI(), Map.of());
    }

    private ResponseEntity<ApiError> buildResponse(HttpStatus status, String message,
                                                   String path, Map<String, String> details) {

        ApiError error = new ApiError(LocalDateTime.now(), status.value(),
                status.getReasonPhrase(), message, path, details);

        return ResponseEntity.status(status).body(error);
    }

}
