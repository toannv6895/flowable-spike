package com.example.spike.decisionservice.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.decisionservice.api.DecisionServiceException;
import com.example.spike.decisionservice.api.ModelReferencePort;
import com.example.spike.form.api.FormException;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.page.api.PageException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps decision service exceptions to stable error payloads. */
@RestControllerAdvice(basePackages = "com.example.spike.decisionservice")
public class DecisionServiceExceptionHandler {

    @ExceptionHandler(DecisionServiceException.class)
    public ResponseEntity<Map<String, Object>> handle(
            DecisionServiceException e) {
        return body(e.getErrorCode(), e.getMessage(), e.getStatus());
    }

    @ExceptionHandler({EngineException.class, ModelReferencePort.PortException.class,
            FormException.class, PageException.class})
    public ResponseEntity<Map<String, Object>> handleShared(
            RuntimeException e) {
        if (e instanceof EngineException modeling) {
            return body(modeling.getErrorCode(), modeling.getMessage(),
                    modeling.getStatus());
        }
        if (e instanceof ModelReferencePort.PortException design) {
            return body(design.getErrorCode(), design.getMessage(),
                    design.getStatus());
        }
        if (e instanceof PageException page) {
            return body(page.getErrorCode(), page.getMessage(),
                    page.getStatus());
        }
        FormException form = (FormException) e;
        return body(form.getErrorCode(), form.getMessage(),
                form.getStatus());
    }

    private ResponseEntity<Map<String, Object>> body(String errorCode,
                                                     String message,
                                                     int status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", errorCode);
        body.put("message", message);
        return ResponseEntity
                .status(HttpStatus.valueOf(status > 0 ? status : 500))
                .body(body);
    }
}
