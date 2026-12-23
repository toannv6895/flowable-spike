package com.example.spike.identity.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.identity.domain.IdentityException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps Identity exceptions to stable error payloads without stack
 * traces. Deliberately NOT scoped by basePackages: identity gates
 * (StepUpGuard) are enforced from controllers in other packages
 * (design deploy, identity admin, future sensitive actions), and a
 * package-scoped advice left those rejections unmapped — the 403
 * propagated as a Boot 500 losing errorCode/stepUpUrl
 * (QA1-M345-STEPUP-500). The handler only claims IdentityException,
 * the identity module's own type, like the other global module
 * handlers (assignment/org/service-registry). It never audits:
 * rejection audit stays with the calling gate (R3), so a mapped
 * rejection is audited exactly once.
 */
@RestControllerAdvice
public class IdentityExceptionHandler {

    @ExceptionHandler(IdentityException.class)
    public ResponseEntity<Map<String, Object>> handle(IdentityException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        if (e.getStepUpUrl() != null) {
            body.put("stepUpUrl", e.getStepUpUrl());
        }
        int status = e.getStatus() >= 400 && e.getStatus() < 600
                ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }
}
