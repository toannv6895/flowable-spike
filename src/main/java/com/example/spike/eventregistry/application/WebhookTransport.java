package com.example.spike.eventregistry.application;

import java.util.Map;

/** Seam for outbound webhook HTTP so tests can fake the network boundary. */
public interface WebhookTransport {

    record Response(int status, String body) {
    }

    Response send(String method, String url, Map<String, String> headers, String body)
            throws Exception;
}
