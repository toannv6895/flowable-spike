package com.example.spike.web.api;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The {@code /error} dispatch answers the same
 * {@code {errorCode, message}} JSON contract as every module handler,
 * in plain words. Without it, container-level rejections (malformed
 * or traversal-like paths, oversized headers) leak the servlet
 * container's default HTML error page — technology fingerprints and
 * HTTP status text the UI must never show.
 */
@RestController
public class JsonErrorController implements ErrorController {

    @RequestMapping("/error")
    public ResponseEntity<Map<String, Object>> error(
            HttpServletRequest request) {
        Object statusAttribute = request.getAttribute(
                RequestDispatcher.ERROR_STATUS_CODE);
        int status = statusAttribute instanceof Integer code
                ? code : HttpStatus.INTERNAL_SERVER_ERROR.value();
        HttpStatus httpStatus = HttpStatus.resolve(status);
        if (httpStatus == null) {
            httpStatus = HttpStatus.INTERNAL_SERVER_ERROR;
            status = httpStatus.value();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", errorCodeFor(status));
        body.put("message", messageFor(status));
        return ResponseEntity.status(httpStatus).body(body);
    }

    /** Shared with the container-level JSON error valve. */
    public static String errorCodeFor(int status) {
        return switch (status) {
            case 400 -> ApiErrorHandler.ERR_INVALID;
            case 404 -> ApiErrorHandler.ERR_NOT_FOUND;
            case 403 -> "FORBIDDEN";
            case 401 -> "UNAUTHORIZED";
            case 409 -> "CONFLICT";
            default -> status >= 500
                    ? ApiErrorHandler.ERR_INTERNAL
                    : ApiErrorHandler.ERR_INVALID;
        };
    }

    /** Shared with the container-level JSON error valve. */
    public static String messageFor(int status) {
        return switch (status) {
            case 400 -> "The request could not be read; check"
                    + " the values sent and try again";
            case 404 -> "The requested resource was not found";
            case 403 -> "You do not have permission for this";
            case 401 -> "Sign in and try again";
            case 409 -> "This item was just changed by someone"
                    + " else; reload and try again";
            default -> status >= 500
                    ? "Something went wrong; please try again"
                    : "The request could not be completed";
        };
    }
}
