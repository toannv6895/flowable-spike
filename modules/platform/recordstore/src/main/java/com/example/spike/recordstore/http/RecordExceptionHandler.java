package com.example.spike.recordstore.http;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Ánh xạ error code ổn định → HTTP status. Thông điệp không lộ UUID
 * nội bộ/SQL; ngoài quyền và không tồn tại cùng 404 (cổng E4).
 */
@RestControllerAdvice(assignableTypes = {RecordController.class,
        DataActionController.class, MovementController.class,
        ProjectionController.class, RecordApprovalController.class})
public class RecordExceptionHandler {

    @ExceptionHandler(RecordStoreException.class)
    public ResponseEntity<Map<String, String>> handle(
            RecordStoreException e) {
        HttpStatus status = switch (e.errorCode()) {
            case ErrorCodes.NOT_FOUND, ErrorCodes.ACTION_NOT_FOUND,
                    ErrorCodes.MOVEMENT_TARGET_NOT_FOUND ->
                    HttpStatus.NOT_FOUND;
            case ErrorCodes.VERSION_CONFLICT, ErrorCodes.UNIQUE_VIOLATION,
                    ErrorCodes.REFERENCE_BLOCKED, ErrorCodes.STATE_LOCKED,
                    ErrorCodes.ACTION_IDEMPOTENCY_CONFLICT,
                    ErrorCodes.ACTION_LOCK_CONFLICT,
                    ErrorCodes.ALREADY_REVERSED,
                    ErrorCodes.BALANCE_NOT_ZERO,
                    ErrorCodes.SOURCE_HAS_MOVEMENTS,
                    ErrorCodes.APPROVAL_SNAPSHOT_STALE,
                    ErrorCodes.APPROVAL_ALREADY_VOTED,
                    ErrorCodes.APPROVAL_CLOSED,
                    ErrorCodes.APPROVAL_EXPIRED ->
                    HttpStatus.CONFLICT;
            case ErrorCodes.TRANSITION_FORBIDDEN, "RECORD_FORBIDDEN",
                    ErrorCodes.GUARD_OVERRIDE_FORBIDDEN,
                    ErrorCodes.RECONCILIATION_FORBIDDEN,
                    ErrorCodes.ACCESS_FORBIDDEN,
                    ErrorCodes.APPROVAL_FORBIDDEN,
                    ErrorCodes.APPROVAL_SOD_VIOLATION ->
                    HttpStatus.FORBIDDEN;
            case ErrorCodes.ACTION_GUARD_BLOCKED,
                    ErrorCodes.ACTION_GOVERNOR_LIMIT,
                    ErrorCodes.INVALID_TRANSITION,
                    ErrorCodes.BALANCE_GUARD_VIOLATED,
                    ErrorCodes.BALANCE_OVERFLOW,
                    ErrorCodes.MOVEMENT_DELTA_ZERO,
                    ErrorCodes.MOVEMENT_SCALE_EXCEEDED,
                    ErrorCodes.NOTHING_TO_REVERSE,
                    ErrorCodes.REVERSAL_OF_REVERSAL,
                    ErrorCodes.OPENING_NOT_FIRST ->
                    HttpStatus.UNPROCESSABLE_ENTITY;
            case ErrorCodes.RECORD_TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
            case ErrorCodes.REQUIRES_POSTGRES,
                    "RECORD_EXPRESSION_ENGINE_UNAVAILABLE",
                    "RECORD_STORE_ERROR" -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }

    @ExceptionHandler(RecordHttpException.class)
    public ResponseEntity<Map<String, String>> handle(
            RecordHttpException e) {
        return ResponseEntity.status(e.status()).body(Map.of(
                "errorCode", e.errorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }
}
