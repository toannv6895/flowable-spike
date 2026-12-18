package com.example.spike.modeling.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.design.domain.DesignException;
import com.example.spike.modeling.domain.ModelingException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Modeling exceptions to stable {@code {errorCode, message}} payloads. */
@RestControllerAdvice(basePackages = "com.example.spike.modeling")
public class ModelingExceptionHandler {

    /** Sequence/security registry errors raised during case start. */
    @ExceptionHandler(DesignException.class)
    public ResponseEntity<Map<String, Object>> handleDesign(
            DesignException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    @ExceptionHandler(ModelingException.class)
    public ResponseEntity<Map<String, Object>> handle(ModelingException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }
}
