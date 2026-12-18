package com.example.spike.content.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.domain.ContentException;
import com.example.spike.modeling.domain.ModelingException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** Maps Content exceptions to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.content")
public class ContentExceptionHandler {

    @ExceptionHandler(ContentException.class)
    public ResponseEntity<Map<String, Object>> handle(ContentException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        if (e.getProblemId() != null) {
            body.put("problemId", e.getProblemId());
        }
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** Design permission gate for document model authoring (DOC-04). */
    @ExceptionHandler(ModelingException.class)
    public ResponseEntity<Map<String, Object>> handleModeling(ModelingException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** Servlet multipart limit hit before the service size check. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(
            MaxUploadSizeExceededException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", ContentConstants.ERR_INVALID);
        body.put("problemId", ContentConstants.PROBLEM_FILE_TOO_LARGE);
        body.put("message", "Uploaded file exceeds the maximum size");
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(body);
    }
}
