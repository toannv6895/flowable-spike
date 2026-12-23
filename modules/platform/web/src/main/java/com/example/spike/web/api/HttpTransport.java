package com.example.spike.web.api;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/**
 * Transport abstraction so REST execution can be tested with an in-process
 * stub where direct TCP is unavailable, and so production can swap in a
 * client with connection pooling, retries and observability.
 *
 * <p>Step 6a home: {@code web.api} (consumer allowlist frozen in
 * the architecture ratchet).
 *
 * <p>Production sends go through
 * {@link #send(EgressTarget, String, Map, String)}: the caller runs
 * {@link EgressGuard} first (before resolving any secret) and the
 * transport connects only to the target's pinned addresses, with
 * the canonical hostname kept for TLS SNI/hostname verification
 * and Host, no proxy, and redirects never followed. The raw
 * URL form remains only as the test-fake seam; the production
 * transport refuses it (fail-closed, no unpinned connect).
 */
public interface HttpTransport {

    record Response(int status, String body, Map<String, String> headers) {
        public Response(int status, String body) {
            this(status, body, Map.of());
        }
    }

    /**
     * Raw seam for test fakes. Production implementations must
     * refuse this form; real callers use the pinned-target form.
     */
    Response send(String method, String url, Map<String, String> headers, String body)
            throws IOException, InterruptedException;

    /**
     * Pinned send: connect only to {@code target}'s checked
     * addresses. The default delegates to the raw form so lambda
     * test fakes keep working; the production transport overrides
     * it with the real pinned connect and claims the target
     * (single-use, 30s TTL).
     */
    default Response send(EgressTarget target, String method,
                          Map<String, String> headers, String body)
            throws IOException, InterruptedException {
        return send(method, target.uri().toString(), headers, body);
    }

    /** Pinned send with caller timeouts (OIDC/directory paths). */
    default Response send(EgressTarget target, String method,
                          Map<String, String> headers, String body,
                          Duration connectTimeout, Duration requestTimeout)
            throws IOException, InterruptedException {
        return send(target, method, headers, body);
    }
}
