package com.example.spike.engineshared.application;

import java.io.IOException;
import java.util.Map;

/**
 * Transport seam for the modeling HTTP task so tests can substitute a
 * fake transport (no sockets) and production uses
 * {@link JdkModelingHttpTransport} over {@code java.net.http}. The
 * SSRF guard, timeouts and size caps live in the JDK implementation;
 * a fake must not be wired outside tests.
 */
public interface ModelingHttpTransport {

    record Response(int status, String body, Map<String, String> headers) {
        public Response(int status, String body) {
            this(status, body, Map.of());
        }
    }

    Response send(String method, String url, Map<String, String> headers,
                  String body) throws IOException, InterruptedException;
}
