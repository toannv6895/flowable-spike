package com.example.spike.recordmodel.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.recordmodel.api.RecordModelException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Lỗi định nghĩa: error code ổn định + thông điệp tiếng Việt + chi tiết. */
@RestControllerAdvice
public class RecordModelExceptionHandler {

    @ExceptionHandler(RecordModelException.class)
    public ResponseEntity<Map<String, Object>> handle(RecordModelException e) {
        HttpStatus status = e.status() >= 400 && e.status() < 600
                ? HttpStatus.valueOf(e.status()) : HttpStatus.BAD_REQUEST;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.errorCode());
        body.put("message", e.getMessage() == null ? "" : e.getMessage());
        if (!e.details().isEmpty()) {
            body.put("details", e.details());
        }
        return ResponseEntity.status(status).body(body);
    }
}
