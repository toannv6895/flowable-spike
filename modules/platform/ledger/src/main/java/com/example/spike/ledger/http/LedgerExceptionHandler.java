package com.example.spike.ledger.http;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.example.spike.ledger.api.LedgerException;

/** Map lỗi ledger thành {code,message}; không lộ stack/SQL. */
@RestControllerAdvice(basePackages = "com.example.spike.ledger.http")
class LedgerExceptionHandler {

    @ExceptionHandler(LedgerException.class)
    ResponseEntity<Map<String, String>> handle(LedgerException ex) {
        return ResponseEntity.status(ex.getStatus()).body(Map.of(
                "code", ex.getErrorCode(),
                "message", ex.getMessage() == null ? "" : ex.getMessage()));
    }
}
