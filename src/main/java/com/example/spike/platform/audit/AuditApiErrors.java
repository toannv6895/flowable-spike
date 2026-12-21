package com.example.spike.platform.audit;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * One error contract for every audit endpoint (/api/audit/** and
 * the Hub audit/app-logs endpoints): {errorCode, message}, the
 * same shape /api/hub/** returns — never the framework default
 * {timestamp, status, error, path} body.
 */
public final class AuditApiErrors {

    public static final String ERR_FORBIDDEN = "HUB_FORBIDDEN";
    public static final String ERR_INVALID = "HUB_INVALID";
    public static final String ERR_UNAVAILABLE = "HUB_UNAVAILABLE";

    private AuditApiErrors() {
    }

    public static ResponseEntity<Map<String, Object>> forbidden(
            String message) {
        return of(HttpStatus.FORBIDDEN, ERR_FORBIDDEN, message);
    }

    public static ResponseEntity<Map<String, Object>> invalid(
            String message) {
        return of(HttpStatus.BAD_REQUEST, ERR_INVALID, message);
    }

    public static ResponseEntity<Map<String, Object>> unavailable(
            String message) {
        return of(HttpStatus.SERVICE_UNAVAILABLE, ERR_UNAVAILABLE,
                message);
    }

    private static ResponseEntity<Map<String, Object>> of(
            HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", code);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
