package com.example.spike.web.api;

import java.io.IOException;

/**
 * An outbound URL was refused by {@link EgressGuard} before any
 * socket was opened. The message names only scheme, host and port —
 * never user-info, path or query, which may carry credentials.
 * Callers map this to their existing error contract (Service
 * Registry {@code SERVICE_HOST_NOT_ALLOWED}, OIDC 502, webhook
 * audit {@code FAILED}/probe {@code BLOCKED}, modeling
 * {@code IOException}).
 */
public class EgressBlockedException extends IOException {

    public enum Reason {
        SCHEME,
        USERINFO,
        HOST_MISSING,
        NOT_ALLOWLISTED,
        NON_PUBLIC,
        METADATA
    }

    private final Reason reason;
    private final String host;

    public EgressBlockedException(Reason reason, String host,
                                  String message) {
        super(message);
        this.reason = reason;
        this.host = host;
    }

    public Reason reason() {
        return reason;
    }

    /** Normalized host that was refused, or null if none parsed. */
    public String host() {
        return host;
    }
}
