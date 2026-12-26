package com.example.spike.web.api;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * Answers ResponseStatusException with its own status instead of letting
 * response.sendError dispatch to /error, where the BFF filter sees no
 * authentication and replaces the status with a 401 Bearer challenge.
 */
@RestControllerAdvice
public class ResponseStatusExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> responseStatus(
            ResponseStatusException e) {
        int statusValue = e.getStatusCode().value();
        String reason = e.getReason();
        String message = (statusValue >= 500 || reason == null
                || reason.isBlank())
                ? JsonErrorController.messageFor(statusValue)
                : reason;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", JsonErrorController.errorCodeFor(statusValue));
        body.put("message", message);

        HttpHeaders headers = new HttpHeaders();
        HttpHeaders source = e.getHeaders();
        if (source != null) {
            source.forEach((name, values) -> {
                // WWW-Authenticate on a BFF error triggers client token refresh.
                if (name != null && !HttpHeaders.WWW_AUTHENTICATE
                        .equalsIgnoreCase(name) && values != null) {
                    headers.put(name, new ArrayList<>(values));
                }
            });
        }
        return ResponseEntity.status(e.getStatusCode())
                .headers(headers)
                .body(body);
    }
}
