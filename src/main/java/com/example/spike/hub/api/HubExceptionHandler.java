package com.example.spike.hub.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.hub.domain.HubException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Hub exceptions to stable {errorCode, message} payloads. */
@RestControllerAdvice(basePackages = "com.example.spike.hub")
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
