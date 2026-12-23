package com.example.spike.web.api;

import java.io.IOException;
import java.util.Map;

/**
 * Transport abstraction so REST execution can be tested with an in-process
 * stub where direct TCP is unavailable, and so production can swap in a
 * client with connection pooling, retries and observability.
 *
 * <p>Step 6a home: {@code web.api} (consumer allowlist frozen in
 * the architecture ratchet).
 *
 * <p>This is a raw HTTP seam: it performs no SSRF guarding and no host
 * allowlist check. Callers are responsible for validating the URL they
 * pass in (the Service Registry REST path checks its allowlist before
 * sending; other callers must apply their own policy).
 */
public interface HttpTransport {

    record Response(int status, String body, Map<String, String> headers) {
        public Response(int status, String body) {
            this(status, body, Map.of());
        }
    }

    Response send(String method, String url, Map<String, String> headers, String body)
            throws IOException, InterruptedException;
}
