package com.example.spike.assignment.api;

import java.util.Map;

import com.example.spike.assignment.domain.AssignmentException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class AssignmentExceptionHandler {

    @ExceptionHandler(AssignmentException.class)
    public ResponseEntity<Map<String, String>> handle(AssignmentException e) {
        HttpStatus status = e.getStatus() >= 400 && e.getStatus() < 600
                ? HttpStatus.valueOf(e.getStatus()) : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }
}
