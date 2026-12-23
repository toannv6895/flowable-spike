package com.example.spike.serviceregistry.api;

import java.io.IOException;
import java.util.Map;

/**
 * Transport abstraction so REST execution can be tested with an in-process
 * stub where direct TCP is unavailable, and so production can swap in a
 * client with connection pooling, retries and observability.
 *
 * <p>Transitional shared-infrastructure contract published through the
 * Service Registry api (step 3 decision DL-3-1); its long-term home is
 * revisited when the platform module is split in step 6.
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
