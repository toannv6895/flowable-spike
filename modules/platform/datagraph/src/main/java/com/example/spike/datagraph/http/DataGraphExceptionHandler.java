package com.example.spike.datagraph.http;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.example.spike.datagraph.api.DataGraphException;

/** Chuẩn hoá lỗi datagraph: errorCode + message đã sanitize. */
@RestControllerAdvice(assignableTypes = DataGraphController.class)
public class DataGraphExceptionHandler {

    @ExceptionHandler(DataGraphException.class)
    public ResponseEntity<Map<String, String>> handle(
            DataGraphException exception) {
        return ResponseEntity.status(exception.status()).body(Map.of(
                "errorCode", exception.errorCode(),
                "message", exception.getMessage()));
    }
}
