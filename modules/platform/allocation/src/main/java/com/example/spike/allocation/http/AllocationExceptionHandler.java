package com.example.spike.allocation.http;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.example.spike.allocation.api.AllocationException;

/** Map lỗi allocation sang {errorCode, message} + HTTP status. */
@RestControllerAdvice(assignableTypes = AllocationController.class)
class AllocationExceptionHandler {

    @ExceptionHandler(AllocationException.class)
    ResponseEntity<Map<String, String>> handle(
            AllocationException exception) {
        return ResponseEntity.status(exception.getStatus()).body(Map.of(
                "errorCode", exception.getErrorCode(),
                "message", exception.getMessage()));
    }
}
