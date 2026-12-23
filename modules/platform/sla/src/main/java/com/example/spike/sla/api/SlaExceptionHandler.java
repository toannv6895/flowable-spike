package com.example.spike.sla.api;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps SLA exceptions to stable error payloads without stack traces.
 *
 * <p>Malformed/ill-typed JSON deliberately has no handler here: it
 * falls through to the global {@code ApiErrorHandler} (spike-web,
 * which this module depends on) and answers 400
 * {@code INVALID_REQUEST} — the freeze error contract. A module-level
 * {@code HttpMessageNotReadableException} handler returning 422
 * {@code SLA_REQUEST_INVALID} existed in freeze but was shadowed by
 * the global advice there; after the module split the advice order
 * flipped and it became live, breaking the contract (QA3-R1). Do not
 * re-add one without a decision log changing the contract. The
 * multilevel controller keeps its own controller-local 422
 * {@code SLA_ML_INVALID} handler, unchanged in both trees.
 */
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
}
