package com.example.spike.platform.api;

import java.util.LinkedHashMap;
import java.util.Map;

import org.flowable.common.engine.api.FlowableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Fallback error contract for every /api/** route: module handlers
 * keep their own codes for their own exceptions (more specific
 * types win), but framework/engine failures that no module maps —
 * unknown route, malformed body, a gateway that matches no outgoing
 * flow on submit — still answer {errorCode, message} in human
 * words, never the framework default {timestamp, status, error,
 * path} body with its internal path.
 */
@RestControllerAdvice
public class ApiErrorHandler {

    static final String ERR_NOT_FOUND = "NOT_FOUND";
    static final String ERR_INVALID = "INVALID_REQUEST";
    static final String ERR_INTERNAL = "INTERNAL_ERROR";

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(
            NoResourceFoundException e) {
        return of(HttpStatus.NOT_FOUND, ERR_NOT_FOUND,
                "The requested resource was not found");
    }

    @ExceptionHandler({HttpMessageNotReadableException.class,
            HttpMediaTypeNotSupportedException.class,
            HttpRequestMethodNotSupportedException.class})
    public ResponseEntity<Map<String, Object>> malformed(
            Exception e) {
        HttpStatus status = e instanceof HttpRequestMethodNotSupportedException
                ? HttpStatus.METHOD_NOT_ALLOWED
                : e instanceof HttpMediaTypeNotSupportedException
                        ? HttpStatus.UNSUPPORTED_MEDIA_TYPE
                        : HttpStatus.BAD_REQUEST;
        return of(status, ERR_INVALID,
                "The request could not be read; check the values"
                        + " sent and try again");
    }

    /**
     * Engine failures no module handler claimed. A submitted value
     * that matches no outgoing gateway flow (or a missing value a
     * condition needs) is caller data error: clean 400. Anything
     * else is a generic 500 that leaks no engine internals.
     */
    @ExceptionHandler(FlowableException.class)
    public ResponseEntity<Map<String, Object>> engine(
            FlowableException e) {
        for (Throwable cause = e; cause != null;
                cause = cause.getCause()) {
            String name = cause.getClass().getSimpleName();
            if (name.contains("AlreadyClaimed")
                    || name.contains("OptimisticLocking")
                    || name.equals("FlowableObjectNotFoundException")
                    || name.equals("ObjectNotFoundException")) {
                return of(HttpStatus.CONFLICT, "CONFLICT",
                        "This item was just changed by someone else;"
                                + " reload and try again");
            }
            String message = cause.getMessage();
            if (message != null
                    && message.contains("No outgoing sequence flow")) {
                return of(HttpStatus.BAD_REQUEST, ERR_INVALID,
                        "Cannot complete this task with these values:"
                                + " they do not match any next step."
                                + " Check the entered values and try"
                                + " again");
            }
            if (cause.getClass().getSimpleName()
                    .equals("PropertyNotFoundException")) {
                return of(HttpStatus.BAD_REQUEST, ERR_INVALID,
                        "Cannot complete this task yet: a required"
                                + " value is missing");
            }
        }
        org.slf4j.LoggerFactory.getLogger(ApiErrorHandler.class)
                .warn("Unmapped engine failure: {}: {}",
                        e.getClass().getName(), e.getMessage());
        return of(HttpStatus.INTERNAL_SERVER_ERROR, ERR_INTERNAL,
                "Something went wrong; please try again");
    }

    private static ResponseEntity<Map<String, Object>> of(
            HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", code);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
