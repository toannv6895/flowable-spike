package com.example.spike.audit.api;

/**
 * Per-request audit context (module/screen/session/IP/correlation),
 * set by the app assembly's request filter and merged into every
 * audit row written on that thread when the event itself does not
 * carry the field. This is how existing writers gain
 * module/screen/session/IP/correlation without each call site
 * threading HTTP state through its service layer.
 *
 * <p>{@code sessionId} and {@code ip} are raw caller values held
 * only for the request duration; the writer stores a truncated
 * session hash and a truncated IP prefix, never the raw values.
 * The holder must be cleared in a {@code finally} by whoever sets
 * it (thread-pool reuse must not leak one request's context into
 * the next).
 */
public final class AuditRequestContext {

    public record Current(String module, String screen, String sessionId,
                          String ip, String correlationId) {
    }

    private static final ThreadLocal<Current> CURRENT =
            new ThreadLocal<>();

    private AuditRequestContext() {
    }

    public static void set(Current current) {
        if (current == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(current);
        }
    }

    public static Current current() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }
}
