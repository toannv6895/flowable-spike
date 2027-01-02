package com.example.spike.form.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.form.api.FormException;
import com.example.spike.engineshared.api.EngineException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** Maps Form exceptions (step 7c2: handler in http so form.api stays api-clean for API_ONLY; basePackages scope unchanged) to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.form")
public class FormExceptionHandler {

    @ExceptionHandler(FormException.class)
    public ResponseEntity<Map<String, Object>> handle(FormException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("code", e.getErrorCode());
        body.put("message", e.getMessage());
        body.putAll(e.getDetails());
        if (e.getProblemId() != null) {
            body.put("problemId", e.getProblemId());
        }
        if (!e.getProblems().isEmpty()) {
            // "validations" for definition errors (existing clients),
            // "problems" for submission errors (runtime contract).
            body.put("validations", e.getProblems());
            body.put("problems", e.getProblems());
        }
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** ABAC/security-policy denials surface with their own status/code. */
    @ExceptionHandler(EngineException.class)
    public ResponseEntity<Map<String, Object>> handleModeling(
            EngineException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** Servlet multipart limit hit before the service size check. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(MaxUploadSizeExceededException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", ErrorCodes.FILE_INVALID);
        body.put("message", "Uploaded file exceeds the maximum size");
        body.put("problemId", ProblemIds.FILE_TOO_LARGE);
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(body);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", ErrorCodes.DEFINITION_INVALID);
        body.put("message", "Request body must be valid JSON");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }
}
