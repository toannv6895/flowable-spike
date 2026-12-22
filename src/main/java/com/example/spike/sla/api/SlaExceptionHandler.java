package com.example.spike.sla.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.sla.domain.SlaException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps SLA exceptions to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.sla")
public class SlaExceptionHandler {

    @ExceptionHandler(SlaException.class)
    public ResponseEntity<Map<String, Object>> handle(SlaException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        if (!e.getProblems().isEmpty()) {
            body.put("validations", e.getProblems());
        }
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /**
     * A concurrent writer won (optimistic lock / row lock / unique
     * dedupe constraint): the effect happened exactly once, so the
     * loser gets a retryable 409, never a raw 500 (QA2-06).
     */
    @ExceptionHandler({ConcurrencyFailureException.class,
            DataIntegrityViolationException.class})
    public ResponseEntity<Map<String, Object>> handleConflict(
            RuntimeException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", "SLA_CONFLICT");
        body.put("message",
                "Concurrent update conflict; reload and retry");
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** Malformed/ill-typed JSON body: 422, never 500 (QA2-07). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(
            HttpMessageNotReadableException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", "SLA_REQUEST_INVALID");
        body.put("message", "Request body is not valid for this endpoint");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(body);
    }
}
