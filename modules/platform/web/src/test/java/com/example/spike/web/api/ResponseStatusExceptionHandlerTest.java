package com.example.spike.web.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

/**
 * The advice carries the exception's own status to the client. Losing it to
 * response.sendError costs the caller a 401 with a Bearer challenge.
 */
class ResponseStatusExceptionHandlerTest {

    private final ResponseStatusExceptionHandler handler =
            new ResponseStatusExceptionHandler();

    private ResponseEntity<Map<String, Object>> handle(int status,
            String reason) {
        return handler.responseStatus(new ResponseStatusException(
                HttpStatus.valueOf(status), reason));
    }

    @Test
    void maps4xxStatusesWithoutWwwAuthenticate() {
        Map<Integer, String> expectedCodes = Map.of(
                400, "INVALID_REQUEST", 401, "UNAUTHORIZED",
                403, "FORBIDDEN", 404, "NOT_FOUND", 409, "CONFLICT",
                422, JsonErrorController.errorCodeFor(422));
        for (Map.Entry<Integer, String> entry : expectedCodes.entrySet()) {
            int status = entry.getKey();
            ResponseEntity<Map<String, Object>> response =
                    handle(status, "reason-" + status);
            assertEquals(status, response.getStatusCode().value());
            assertEquals(entry.getValue(), response.getBody().get("errorCode"));
            assertEquals("reason-" + status, response.getBody().get("message"));
            assertEquals(2, response.getBody().size());
            assertNull(response.getHeaders().getFirst(HttpHeaders
                    .WWW_AUTHENTICATE));
        }
    }

    /**
     * Spring's own ResponseStatusException keeps getHeaders() read-only and
     * empty, so only a subclass can carry response headers; the handler must
     * pass them through except for a Bearer challenge.
     */
    private static final class ChallengedException extends ResponseStatusException {
        private final HttpHeaders headers = new HttpHeaders();

        ChallengedException(HttpStatus status, String reason) {
            super(status, reason);
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }

    @Test
    void neverLeaks5xxReasonAndStripsSuppliedWwwAuthenticate() {
        ResponseEntity<Map<String, Object>> leaked = handler.responseStatus(
                new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "SQLSyntaxErrorException: password=secret"));
        assertEquals(500, leaked.getStatusCode().value());
        assertEquals("INTERNAL_ERROR", leaked.getBody().get("errorCode"));
        assertEquals(JsonErrorController.messageFor(500),
                leaked.getBody().get("message"));
        String message = String.valueOf(leaked.getBody().get("message"));
        assertFalse(message.contains("SQL"), message);
        assertFalse(message.contains("password"), message);

        ChallengedException challenged = new ChallengedException(
                HttpStatus.UNAUTHORIZED, "denied");
        challenged.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        challenged.getHeaders().set(HttpHeaders.RETRY_AFTER, "5");
        ResponseEntity<Map<String, Object>> response =
                handler.responseStatus(challenged);
        assertEquals(401, response.getStatusCode().value());
        assertNull(response.getHeaders().get(HttpHeaders.WWW_AUTHENTICATE));
        assertEquals("5", response.getHeaders().getFirst("Retry-After"));
    }

    @Test
    void nullReasonFallsBackToDefaultMessage() {
        ResponseEntity<Map<String, Object>> response = handle(404, null);
        assertEquals(404, response.getStatusCode().value());
        assertTrue(JsonErrorController.messageFor(404)
                .equals(response.getBody().get("message")));
    }

    @Test
    void blankReasonFallsBackToDefaultMessage() {
        ResponseEntity<Map<String, Object>> response = handle(409, "   ");
        assertEquals(JsonErrorController.messageFor(409),
                response.getBody().get("message"));
    }
}
