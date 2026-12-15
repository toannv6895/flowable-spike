package com.example.spike.serviceregistry.api;

import java.util.Map;

import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Service Registry errors to the API error response shape. */
@RestControllerAdvice
public class ServiceRegistryExceptionHandler {

    @ExceptionHandler(ServiceRegistryException.class)
    public ResponseEntity<Map<String, String>> handle(ServiceRegistryException e) {
        HttpStatus status = e.getStatus() >= 400 && e.getStatus() < 600
                ? HttpStatus.valueOf(e.getStatus()) : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }
}
