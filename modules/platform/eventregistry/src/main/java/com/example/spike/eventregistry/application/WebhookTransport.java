package com.example.spike.eventregistry.application;

import java.util.Map;

import com.example.spike.web.api.EgressTarget;

/** Seam for outbound webhook HTTP so tests can fake the network boundary. */
public interface WebhookTransport {

    record Response(int status, String body) {
    }

    /** Raw seam for test fakes; production refuses this form. */
    Response send(String method, String url, Map<String, String> headers, String body)
            throws Exception;

    /**
     * Pinned send (DNS rebinding): connect only to the guard-
     * checked addresses in {@code target}. Default delegates to
     * the raw form for lambda test fakes; the production
     * transport overrides it and claims the target.
     */
    default Response send(EgressTarget target, String method,
                          Map<String, String> headers, String body)
            throws Exception {
        return send(method, target.uri().toString(), headers, body);
    }
}
