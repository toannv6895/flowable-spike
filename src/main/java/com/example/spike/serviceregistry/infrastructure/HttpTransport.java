package com.example.spike.serviceregistry.infrastructure;

import java.io.IOException;
import java.util.Map;

/**
 * Transport abstraction so REST execution can be tested with an in-process
 * stub where direct TCP is unavailable, and so production can swap in a
 * client with connection pooling, retries and observability.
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
