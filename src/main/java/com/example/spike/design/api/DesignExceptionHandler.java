package com.example.spike.design.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.design.domain.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps design exceptions to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.design")
public class DesignExceptionHandler {

    @ExceptionHandler(DesignException.class)
    public ResponseEntity<Map<String, Object>> handle(DesignException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** Permission gate shared with the Modeling API (403). */
    @ExceptionHandler(ModelingException.class)
    public ResponseEntity<Map<String, Object>> handleModeling(ModelingException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** App-package zip upload over the multipart cap: clean 413. */
    @ExceptionHandler(org.springframework.web.multipart
            .MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(
            org.springframework.web.multipart
                    .MaxUploadSizeExceededException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", ErrorCodes.PACKAGE_ARCHIVE_TOO_LARGE);
        body.put("message", "App package archive exceeds the upload"
                + " size limit");
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(body);
    }

    @ExceptionHandler(org.springframework.web.multipart
            .support.MissingServletRequestPartException.class)
    public ResponseEntity<Map<String, Object>> handleMissingPart(
            org.springframework.web.multipart.support
                    .MissingServletRequestPartException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", ErrorCodes.PACKAGE_ARCHIVE_INVALID);
        body.put("message", "Multipart field '" + e.getRequestPartName()
                + "' is required");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", ErrorCodes.INVALID);
        body.put("message", "Request body must be valid JSON");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }
}
