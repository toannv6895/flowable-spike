package com.example.spike.web.api;

import java.util.LinkedHashMap;
import java.util.Map;

import org.flowable.common.engine.api.FlowableException;
import org.flowable.engine.delegate.BpmnError;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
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
    static final String ERR_CONFLICT = "CONFLICT";

    // Business-error codes our own delegates throw as BpmnError so a
    // modelled boundary event can catch them. When no boundary event
    // catches one, the engine rethrows it at the root scope (message
    // replaced by "No catching boundary event found ..."), and the
    // caller still deserves a clean, actionable answer instead of a
    // generic 500: missing/wrong input is caller data (400), a failed
    // or misconfigured service call is unprocessable (422). The
    // transaction rolled back, so the task stays open either way.
    private static final java.util.Set<String> INPUT_ERROR_CODES =
            java.util.Set.of("INPUT_REQUIRED", "INPUT_TYPE_INVALID",
                    "INPUT_EXPRESSION_INVALID");
    private static final java.util.Set<String> SERVICE_ERROR_CODES =
            java.util.Set.of("SERVICE_CALL_FAILED",
                    "SERVICE_BAD_RESPONSE", "SERVICE_NOT_FOUND",
                    "OPERATION_NOT_FOUND", "SERVICE_NOT_CONFIGURED",
                    "SERVICE_TYPE_UNSUPPORTED", "SERVICE_FORBIDDEN",
                    "SERVICE_HOST_NOT_ALLOWED", "MAPPING_INVALID",
                    "OUTPUT_MISSING", "OUTPUT_SCHEMA_INVALID",
                    "AUTH_TYPE_UNSUPPORTED", "OAUTH2_TOKEN_FAILED",
                    "SECRET_NOT_FOUND", "SQL_NOT_ALLOWED",
                    "BEAN_TYPE_INVALID");
    private static final String SERVICE_HTTP_PREFIX = "SERVICE_HTTP_";
    private static final String HTTP_PREFIX = "HTTP_";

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

    /** A non-numeric paging/filter parameter is a clear 400 naming
     * the parameter, never a framework default body (GF-3/GF-5). */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> typeMismatch(
            MethodArgumentTypeMismatchException e) {
        return of(HttpStatus.BAD_REQUEST, ERR_INVALID,
                "Parameter '" + e.getName()
                        + "' must be a valid value; check it and"
                        + " try again");
    }

    /**
     * A status carried by the exception itself is answered with that status
     * and this contract body. Returning here instead of letting the
     * framework call response.sendError keeps Tomcat from dispatching
     * /error, which arrives without an authentication and would be answered
     * as a fresh 401 with a Bearer challenge. A 5xx reason stays internal.
     */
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
        if (e.getHeaders() != null && !e.getHeaders().isEmpty()) {
            e.getHeaders().forEach((name, values) -> {
                // Never forward WWW-Authenticate: BFF clients treat it as
                // token expiry, and 401 responses here must not mint
                // Bearer challenges.
                if (name != null && !HttpHeaders.WWW_AUTHENTICATE
                        .equalsIgnoreCase(name) && values != null) {
                    headers.put(name, new java.util.ArrayList<>(values));
                }
            });
        }
        return ResponseEntity.status(e.getStatusCode())
                .headers(headers)
                .body(body);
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
            if (cause instanceof BpmnError bpmnError) {
                return businessError(bpmnError);
            }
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

    /**
     * An uncaught business error: expected exceptional condition, not
     * an internal failure. Answer by category in plain words; the
     * machine code stays in the errorCode field for API callers and
     * never inside the human message.
     */
    private static ResponseEntity<Map<String, Object>> businessError(
            BpmnError error) {
        String code = error.getErrorCode() == null
                ? ERR_INVALID : error.getErrorCode();
        if (INPUT_ERROR_CODES.contains(code)) {
            return of(HttpStatus.BAD_REQUEST, code,
                    "Cannot continue yet: a required value is missing"
                            + " or has the wrong form. Provide it and"
                            + " try again");
        }
        if (SERVICE_ERROR_CODES.contains(code)
                || code.startsWith(SERVICE_HTTP_PREFIX)
                || code.startsWith(HTTP_PREFIX)) {
            return of(HttpStatus.UNPROCESSABLE_ENTITY, code,
                    "A service call in this process could not be"
                            + " completed; check the service"
                            + " configuration and try again");
        }
        return of(HttpStatus.UNPROCESSABLE_ENTITY, code,
                "The process stopped on a business condition that"
                        + " has no handling step in the model; check"
                        + " the model and try again");
    }

    private static ResponseEntity<Map<String, Object>> of(
            HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", code);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
