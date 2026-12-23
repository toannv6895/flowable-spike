package com.example.spike.web.api;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A URL whose DNS answer has been resolved once, classified by
 * {@link EgressGuard}, and pinned for the connect (P0 residual
 * cụm G, DNS rebinding). The transport must connect only to
 * {@link #pinnedAddresses()} while keeping {@link #host()} as the
 * TLS SNI / hostname-verification name and the HTTP Host authority
 * in {@link #uri()} (canonical host spelling: lower-case,
 * trailing dot stripped, IDN as punycode, IP literals canonical).
 *
 * <p>A target is single-use and short-lived: {@link #claim()}
 * succeeds exactly once and only within {@link #TTL} of the guard
 * check. A retry must run the guard again and obtain a fresh
 * target, so a stale or replayed target can never connect to an
 * address checked under an older policy/DNS answer.
 *
 * <p>Only {@link EgressGuard} creates targets (package-private
 * constructor): callers cannot forge a pinned private address
 * through this type.
 */
public final class EgressTarget {

    /** Maximum age of a guard check when the send starts. */
    public static final Duration TTL = Duration.ofSeconds(30);

    private final URI uri;
    private final String host;
    private final int port;
    private final List<InetAddress> pinnedAddresses;
    private final EgressPolicy.TrustClass trustClass;
    private final Instant checkedAt;
    private final AtomicBoolean claimed = new AtomicBoolean();

    EgressTarget(URI uri, String host, int port,
                 List<InetAddress> pinnedAddresses,
                 EgressPolicy.TrustClass trustClass, Instant checkedAt) {
        this.uri = uri;
        this.host = host;
        this.port = port;
        this.pinnedAddresses = List.copyOf(pinnedAddresses);
        this.trustClass = trustClass;
        this.checkedAt = checkedAt;
    }

    /** Canonical URI (canonical authority, fragment stripped). */
    public URI uri() {
        return uri;
    }

    /** Canonical host: SNI / hostname-verification / Host name. */
    public String host() {
        return host;
    }

    /** Effective port (explicit or scheme default). */
    public int port() {
        return port;
    }

    /** The exact checked addresses; connect fallback stays inside. */
    public List<InetAddress> pinnedAddresses() {
        return pinnedAddresses;
    }

    public EgressPolicy.TrustClass trustClass() {
        return trustClass;
    }

    public Instant checkedAt() {
        return checkedAt;
    }

    /**
     * Claim this target for one send. Throws when the target was
     * already used or the guard check is older than {@link #TTL};
     * the caller must re-run the guard instead of retrying with
     * the same target.
     */
    public void claim() throws IOException {
        if (!claimed.compareAndSet(false, true)) {
            throw new IOException("Pinned egress target for host "
                    + host + " was already used; re-run the egress "
                    + "guard for a fresh target");
        }
        if (checkedAt.plus(TTL).isBefore(Instant.now())) {
            throw new IOException("Pinned egress target for host "
                    + host + " expired (guard check older than "
                    + TTL.toSeconds() + "s); re-run the egress guard");
        }
    }
}
