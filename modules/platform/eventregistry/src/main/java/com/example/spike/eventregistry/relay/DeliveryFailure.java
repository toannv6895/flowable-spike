package com.example.spike.eventregistry.relay;

/**
 * Handler failure classification (design 02 section 3.3). Transient
 * failures reschedule with exponential backoff until maxAttempts;
 * permanent failures go straight to FAILED (DLQ) without burning the
 * remaining attempts. Any other RuntimeException from a handler is
 * treated as transient by the relay.
 */
public abstract class DeliveryFailure extends RuntimeException {

    protected DeliveryFailure(String message) {
        super(message);
    }

    protected DeliveryFailure(String message, Throwable cause) {
        super(message, cause);
    }

    /** Retry later: downstream down, timeout before acceptance, 5xx. */
    public static final class Transient extends DeliveryFailure {
        public Transient(String message) {
            super(message);
        }

        public Transient(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Never retry as-is: invalid payload, unknown destination, 4xx. */
    public static final class Permanent extends DeliveryFailure {
        public Permanent(String message) {
            super(message);
        }

        public Permanent(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
