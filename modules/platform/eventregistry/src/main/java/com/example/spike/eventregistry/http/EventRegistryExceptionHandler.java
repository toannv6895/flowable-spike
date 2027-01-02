package com.example.spike.eventregistry.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.eventregistry.api.EventRegistryException;
import com.example.spike.kernel.error.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Channel/Event exceptions to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.eventregistry")
public class EventRegistryExceptionHandler {

    /** Relay ops service errors (404 cross-tenant, 409 state). */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApi(
            ApiException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status))
                .body(body);
    }

    @ExceptionHandler(EventRegistryException.class)
    public ResponseEntity<Map<String, Object>> handle(EventRegistryException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        if (!e.getProblems().isEmpty()) {
            body.put("validations", e.getProblems());
        }
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }
}
