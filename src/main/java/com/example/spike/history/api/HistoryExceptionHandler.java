package com.example.spike.history.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.history.domain.HistoryException;
import com.example.spike.hub.domain.HubException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps history/housekeeping exceptions to stable error payloads. */
@RestControllerAdvice(basePackages = "com.example.spike.history")
public class HistoryExceptionHandler {

    @ExceptionHandler(HistoryException.class)
    public ResponseEntity<Map<String, Object>> handle(
            HistoryException e) {
        return body(e.getErrorCode(), e.getStatus(), e.getMessage());
    }

    /** Hub gate denials keep the Hub error shape. */
    @ExceptionHandler(HubException.class)
    public ResponseEntity<Map<String, Object>> handleHub(
            HubException e) {
        return body(e.getErrorCode(), e.getStatus(), e.getMessage());
    }

    private ResponseEntity<Map<String, Object>> body(String errorCode,
                                                     int status,
                                                     String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", errorCode);
        body.put("message", message);
        return ResponseEntity
                .status(HttpStatus.valueOf(status > 0 ? status : 500))
                .body(body);
    }
}
