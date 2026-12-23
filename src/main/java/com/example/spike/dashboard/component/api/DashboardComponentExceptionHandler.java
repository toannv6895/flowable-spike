package com.example.spike.dashboard.component.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.dashboard.api.ModelReferencePort;
import com.example.spike.dashboard.component.domain.DashboardComponentException;
import com.example.spike.form.api.FormException;
import com.example.spike.modeling.api.ModelingException;
import com.example.spike.page.api.PageException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps dashboard component exceptions to stable error payloads.
 * Scoped to the component controller only (step 6b B3): a package
 * scope over dashboard would also catch DashboardController and
 * change its error shape, which the merge must not do.
 */
@RestControllerAdvice(assignableTypes = DashboardComponentController.class)
public class DashboardComponentExceptionHandler {

    @ExceptionHandler(DashboardComponentException.class)
    public ResponseEntity<Map<String, Object>> handle(
            DashboardComponentException e) {
        return body(e.getErrorCode(), e.getMessage(), e.getStatus());
    }

    @ExceptionHandler({ModelingException.class, ModelReferencePort.PortException.class,
            FormException.class, PageException.class})
    public ResponseEntity<Map<String, Object>> handleShared(
            RuntimeException e) {
        if (e instanceof ModelingException modeling) {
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
