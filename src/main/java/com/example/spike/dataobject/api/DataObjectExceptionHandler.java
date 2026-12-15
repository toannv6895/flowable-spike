package com.example.spike.dataobject.api;

import java.util.Map;

import com.example.spike.dataobject.domain.DataObjectException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class DataObjectExceptionHandler {

    @ExceptionHandler(DataObjectException.class)
    public ResponseEntity<Map<String, String>> handle(DataObjectException e) {
        HttpStatus status = e.getStatus() >= 400 && e.getStatus() < 600
                ? HttpStatus.valueOf(e.getStatus()) : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", e.getErrorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }
}
