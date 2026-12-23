package com.example.spike.inspect.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.inspect.domain.InspectException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Inspect exceptions to stable {errorCode, message}. */
@RestControllerAdvice(basePackages = "com.example.spike.inspect")
public class InspectExceptionHandler {

    @ExceptionHandler(InspectException.class)
    public ResponseEntity<Map<String, Object>> handle(
            InspectException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.valueOf(e.getStatus() > 0
                        ? e.getStatus() : 500))
                .body(body);
    }
}
