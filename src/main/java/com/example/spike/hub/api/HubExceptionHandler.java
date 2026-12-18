package com.example.spike.hub.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.hub.domain.HubException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Hub exceptions to stable {errorCode, message} payloads. */
@RestControllerAdvice(basePackages = "com.example.spike.hub")
public class HubExceptionHandler {

    @ExceptionHandler(HubException.class)
    public ResponseEntity<Map<String, Object>> handle(HubException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.valueOf(e.getStatus() > 0
                        ? e.getStatus() : 500))
                .body(body);
    }
}
