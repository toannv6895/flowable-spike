package com.example.spike.hub.api;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Hub exceptions to stable {errorCode, message} payloads. */
// Scoped to the hub controllers that existed before step 6a moved the
// audit controllers into hub.api: those keep their previous handler
// chain (controller-local handlers + the global ApiErrorHandler), so
// an engine failure on /api/audit/** does not change shape/status.
// assignableTypes, not basePackageClasses: the latter scopes by the
// package of the listed classes and would also capture the audit
// controllers sharing hub.api (pinned by HubExceptionHandlerScopeTest).
// HubSecretController is listed explicitly: without it every secret
// error (403 reader/empty identity, 404 cross-tenant, 400 invalid,
// 503 store disabled) escaped as a 500 instead of its HubException
// status (QA hub-inspect-2 §6.1; pinned by HubSecretHttpTest).
// HubOAuthClientController is listed for the same reason: its
// 403/404/400/409 HubExceptions must keep their status and stable
// error code instead of escaping as a 500 (lát 1, 2026-12-24).
// Parity 2026-12-24 controllers listed for the same reason:
// tenant-variable/panel/ops 403/404/400 must keep HubException
// status + error code instead of escaping as a 500.
@RestControllerAdvice(assignableTypes = {HubController.class,
        AuditSiloBackfillController.class,
        HubSecretController.class,
        HubOAuthClientController.class,
        HubTenantVariableController.class,
        HubPanelController.class,
        HubOpsController.class})
public class HubExceptionHandler {

    /** Engine rejection (e.g. suspended instance) is a clean 400. */
    @ExceptionHandler(org.flowable.common.engine.api.FlowableException.class)
    public ResponseEntity<Map<String, Object>> handleEngine(
            org.flowable.common.engine.api.FlowableException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode",
                com.example.spike.hub.domain.HubConstants.ERR_INVALID);
        body.put("message",
                "The operation is not allowed in the current state");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    /** Migration validation failure: 422 with the engine
     * {@code errors} list, same {errorCode, message} shape. */
    @ExceptionHandler(
            com.example.spike.hub.application.HubMigrationService
                    .MigrationInvalidException.class)
    public ResponseEntity<Map<String, Object>> migrationInvalid(
            com.example.spike.hub.application.HubMigrationService
                    .MigrationInvalidException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        body.put("errors", e.errors());
        return ResponseEntity
                .status(HttpStatus.UNPROCESSABLE_ENTITY).body(body);
    }

    @ExceptionHandler(HubException.class)
    public ResponseEntity<Map<String, Object>> handle(HubException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        return ResponseEntity
                .status(HttpStatus.valueOf(e.getStatus() > 0
                        ? e.getStatus() : 500))
                .body(body);
    }
}
