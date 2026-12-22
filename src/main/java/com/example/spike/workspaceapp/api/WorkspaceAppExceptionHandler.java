package com.example.spike.workspaceapp.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.workspaceapp.domain.ErrorCodes;
import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Workspace App exceptions to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.workspaceapp")
public class WorkspaceAppExceptionHandler {

    @ExceptionHandler(WorkspaceAppException.class)
    public ResponseEntity<Map<String, Object>> handle(WorkspaceAppException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /**
     * Design permission gates (ModelingAccessControl) throw
     * ModelingException; without this handler a no-identity/no-group
     * config read/write escaped as 500 instead of fail-closed 403
     * (finding form-page-qa-adversarial-3, style guide 7.4).
     */
    /** App-permission gate (GovernanceService) throws DesignException;
     * map it to its status (403) instead of escaping as 500. */
    @ExceptionHandler(com.example.spike.design.domain.DesignException.class)
    public ResponseEntity<Map<String, Object>> handleDesign(
            com.example.spike.design.domain.DesignException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    @ExceptionHandler(ModelingException.class)
    public ResponseEntity<Map<String, Object>> handleModeling(
            ModelingException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(
            HttpMessageNotReadableException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", ErrorCodes.INVALID);
        body.put("message", "Request body must be valid JSON");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }
}
