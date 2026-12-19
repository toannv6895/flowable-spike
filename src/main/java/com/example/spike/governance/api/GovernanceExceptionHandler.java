package com.example.spike.governance.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.design.domain.DesignException;
import com.example.spike.modeling.domain.ModelingException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Stable error payloads for the governance API. */
@RestControllerAdvice(basePackages = "com.example.spike.governance")
public class GovernanceExceptionHandler {

    @ExceptionHandler(DesignException.class)
    public ResponseEntity<Map<String, Object>> handle(DesignException e) {
        return body(e.getErrorCode(), e.getMessage(), e.getStatus());
    }

    @ExceptionHandler(ModelingException.class)
    public ResponseEntity<Map<String, Object>> handleModeling(
            ModelingException e) {
        return body(e.getErrorCode(), e.getMessage(), e.getStatus());
    }

    private ResponseEntity<Map<String, Object>> body(String code,
                                                     String message,
                                                     int status) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("errorCode", code);
        payload.put("message", message);
        return ResponseEntity
                .status(HttpStatus.valueOf(status > 0 ? status : 500))
                .body(payload);
    }
}
