package com.example.spike.comments.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.comments.domain.CommentException;
import com.example.spike.comments.domain.ErrorCodes;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * Maps comment exceptions to stable, sanitized error payloads
 * ({errorCode, message}) — never a stack trace or another tenant's id.
 */
@RestControllerAdvice(basePackages = "com.example.spike.comments")
public class CommentExceptionHandler {

    @ExceptionHandler(CommentException.class)
    public ResponseEntity<Map<String, Object>> handle(
            CommentException e) {
        return body(e.getErrorCode(), e.getMessage(), e.getStatus());
    }

    /** Concurrent edit/delete that lost the optimistic-lock race. */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(
            ObjectOptimisticLockingFailureException e) {
        CommentException conflict = CommentException.versionConflict();
        return body(conflict.getErrorCode(), conflict.getMessage(),
                conflict.getStatus());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(
            MaxUploadSizeExceededException e) {
        return body(ErrorCodes.ATTACHMENT_REJECTED,
                "Attachment exceeds the size limit", 413);
    }

    private ResponseEntity<Map<String, Object>> body(String errorCode,
                                                     String message,
                                                     int status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", errorCode);
        body.put("message", message);
        return ResponseEntity
                .status(HttpStatus.valueOf(status > 0 ? status : 500))
                .body(body);
    }
}
