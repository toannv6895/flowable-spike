package com.example.spike.page.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.page.api.PageException;
import com.example.spike.page.domain.ErrorCodes;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Page exceptions (step 7c2: handler in http so page.api stays api-clean for API_ONLY; basePackages scope unchanged) to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.page")
public class PageExceptionHandler {

    @ExceptionHandler(PageException.class)
    public ResponseEntity<Map<String, Object>> handle(PageException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        if (e.getProblemId() != null) {
            body.put("problemId", e.getProblemId());
        }
        if (!e.getProblems().isEmpty()) {
            body.put("validations", e.getProblems());
            body.put("problems", e.getProblems());
        }
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", ErrorCodes.DEFINITION_INVALID);
        body.put("message", "Request body must be valid JSON");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }
}
