package com.example.spike.notification.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.design.domain.DesignException;
import com.example.spike.form.domain.FormException;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.notification.domain.NotificationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps notification exceptions to stable error payloads. */
@RestControllerAdvice(basePackages = "com.example.spike.notification")
public class NotificationExceptionHandler {

    @ExceptionHandler(NotificationException.class)
    public ResponseEntity<Map<String, Object>> handle(NotificationException e) {
        return body(e.getErrorCode(), e.getMessage(), e.getStatus());
    }

    /** Design/Work permission gates of the notification model API. */
    @ExceptionHandler({ModelingException.class, DesignException.class,
            FormException.class})
    public ResponseEntity<Map<String, Object>> handleShared(
            RuntimeException e) {
        if (e instanceof ModelingException modeling) {
            return body(modeling.getErrorCode(), modeling.getMessage(),
                    modeling.getStatus());
        }
        if (e instanceof DesignException design) {
            return body(design.getErrorCode(), design.getMessage(),
                    design.getStatus());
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
