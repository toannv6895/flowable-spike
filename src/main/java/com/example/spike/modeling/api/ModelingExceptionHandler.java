package com.example.spike.modeling.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.design.domain.DesignException;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ErrorCodes;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Maps Modeling exceptions to stable {@code {errorCode, message}} payloads. */
@RestControllerAdvice(basePackages = "com.example.spike.modeling")
public class ModelingExceptionHandler {

    /** Sequence/security registry errors raised during case start. */
    @ExceptionHandler(DesignException.class)
    public ResponseEntity<Map<String, Object>> handleDesign(
            DesignException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** Malformed JSON / wrong field types: same {errorCode, message} shape. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(
            HttpMessageNotReadableException e) {
        return body(ErrorCodes.DEFINITION_INVALID, 400,
                "Request body is not valid for this endpoint; check the "
                        + "JSON fields and their types");
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class})
    public ResponseEntity<Map<String, Object>> handleBadParameter(
            Exception e) {
        return body(ErrorCodes.DEFINITION_INVALID, 400,
                "A request parameter is missing or has the wrong type");
    }

    private ResponseEntity<Map<String, Object>> body(String errorCode,
                                                     int status,
                                                     String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", errorCode);
        body.put("message", message);
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /** Unique-constraint races that escape a service map to a clean 409. */
    @ExceptionHandler(
            org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleIntegrity(
            org.springframework.dao.DataIntegrityViolationException e) {
        return body(ErrorCodes.VERSION_CONFLICT, 409,
                "The data changed while saving; reload and try again");
    }

    @ExceptionHandler(ModelingException.class)
    public ResponseEntity<Map<String, Object>> handle(ModelingException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }
}
