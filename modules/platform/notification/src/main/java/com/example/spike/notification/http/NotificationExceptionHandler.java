package com.example.spike.notification.http;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.notification.api.ModelReferencePort;
import com.example.spike.notification.api.NotificationException;
import com.example.spike.engineshared.api.EngineException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps notification exceptions to stable error payloads.
 * Step 8a (cluster A): the copied {@code FormException} branch was
 * dead (nothing in notification throws it; model-API gates go
 * through {@code EngineAccess}/{@code ModelReferencePort}) and is
 * removed, cutting notification -&gt; form. The three remaining
 * mappings keep their exact errorCode/message/status. */
@RestControllerAdvice(basePackages = "com.example.spike.notification")
public class NotificationExceptionHandler {

    @ExceptionHandler(NotificationException.class)
    public ResponseEntity<Map<String, Object>> handle(NotificationException e) {
        return body(e.getErrorCode(), e.getMessage(), e.getStatus());
    }

    /** Design/Work permission gates of the notification model API. */
    @ExceptionHandler({EngineException.class,
            ModelReferencePort.PortException.class})
    public ResponseEntity<Map<String, Object>> handleShared(
            RuntimeException e) {
        if (e instanceof EngineException modeling) {
            return body(modeling.getErrorCode(), modeling.getMessage(),
                    modeling.getStatus());
        }
        ModelReferencePort.PortException design =
                (ModelReferencePort.PortException) e;
        return body(design.getErrorCode(), design.getMessage(),
                design.getStatus());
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
