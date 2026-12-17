package com.example.spike.work.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.work.domain.WorkException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Work exceptions to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.work")
public class WorkExceptionHandler {

    @ExceptionHandler(WorkException.class)
    public ResponseEntity<Map<String, Object>> handle(WorkException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        if (e.getProblemId() != null) {
            body.put("problemId", e.getProblemId());
        }
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** ABAC/security-policy denials surface with their own status/code. */
    @ExceptionHandler(ModelingException.class)
    public ResponseEntity<Map<String, Object>> handleModeling(
            ModelingException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }
}
