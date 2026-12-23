package com.example.spike.design.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ErrorCodes;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Maps engine-model exceptions to stable {@code {errorCode,
 * message}} payloads (step 7c2: moved with the controller to
 * design.http). Scoped by {@code assignableTypes} to the
 * engine-model controller only, with highest precedence, so it
 * never overlaps the design handler ({@code basePackages=design})
 * on the same controller: malformed JSON, bad parameters,
 * integrity 409 and EngineException keep the exact error shape
 * they had in modeling, while every other design controller keeps
 * the design handler's shape.
 */
@RestControllerAdvice(assignableTypes = EngineModelController.class)
@org.springframework.core.annotation.Order(
        org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
public class EngineModelExceptionHandler {

    // Sequence fail-closed errors arrive as EngineException via
    // SequencePort (step 7c: errorCode/status/message translated
    // byte-identically in the design adapter), so no design
    // exception handler remains here.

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

    @ExceptionHandler(EngineException.class)
    public ResponseEntity<Map<String, Object>> handle(EngineException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }
}
