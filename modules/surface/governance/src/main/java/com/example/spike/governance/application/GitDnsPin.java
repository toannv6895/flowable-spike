package com.example.spike.governance.application;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One-shot DNS pin for one https git operation (Hub/Git slice B,
 * anti-rebinding). {@link GovernanceService#pinHttpsEgress}
 * resolves the allowlisted host exactly once, classifies every
 * answer with the kernel {@code AddressScope} vocabulary, and
 * freezes the validated addresses in this object. The git child
 * receives them as {@code http.curloptResolve=host:port:addr,...}
 * so libcurl connects only to a checked address and never
 * re-resolves: a second, rebound DNS answer (public at check
 * time, metadata/private at connect time) is never consulted.
 *
 * <p>Pinning changes only the TCP destination. The remote URL
 * handed to git keeps the real hostname, so TLS SNI, certificate
 * hostname verification ({@code http.sslVerify=true} is forced
 * by the runner) and the askpass host binding all stay bound to
 * the hostname, never to the pinned IP.
 *
 * <p>Single-use with a TTL: {@link #consume(Instant)} may be
 * called once, within {@link #TTL} of the resolution, at git
 * spawn time. The TTL bounds the resolve-to-spawn window (secret
 * resolution and local repo preparation happen in between); it
 * does not bound the connection itself, which the git timeout
 * already does. An expired or reused pin fails closed before
 * git spawns and the caller retries the whole operation, which
 * re-resolves and re-checks. The pin value contains only host,
 * port and IP addresses — never a credential — so it is safe in
 * git argv.
 *
 * <p>An IP-literal remote needs no resolution and cannot
 * rebind; its pin carries no resolve entry (the runner still
 * resets inherited {@code http.curloptResolve} config and
 * forces TLS verification).
 */
final class GitDnsPin {

    /** Resolve-to-spawn window; see class doc. */
    static final Duration TTL = Duration.ofSeconds(120);

    /** Bound argv size; every answer is classified regardless. */
    static final int MAX_ADDRESSES = 16;

    private final String host;
    private final int port;
    /** Canonical address texts; empty for an IP-literal host. */
    private final List<String> addresses;
    private final Instant expiresAt;
    private final AtomicBoolean consumed = new AtomicBoolean();

    private GitDnsPin(String host, int port,
                      List<String> addresses, Instant now) {
        this.host = host;
        this.port = port;
        this.addresses = addresses;
        this.expiresAt = now.plus(TTL);
    }

    /**
     * Freeze the validated answers for {@code host:port}.
     * Resolver order is preserved (libcurl tries in order),
     * duplicates drop, the list caps at {@link #MAX_ADDRESSES}
     * after classification of the full answer set by the caller.
     * Scoped IPv6 answers are rejected: the scope is not part of
     * the address bytes, so pinning one would silently connect
     * on a different interface than the one that was checked.
     */
    static GitDnsPin of(String host, int port,
                        List<InetAddress> resolved, Instant now) {
        LinkedHashSet<String> texts = new LinkedHashSet<>();
        for (InetAddress address : resolved) {
            if (address instanceof Inet6Address v6
                    && v6.getScopeId() != 0) {
                throw invalid("git remote host resolves to a "
                        + "scoped address and is not allowed");
            }
            texts.add(addressText(address));
            if (texts.size() >= MAX_ADDRESSES) {
                break;
            }
        }
        if (texts.isEmpty()) {
            throw invalid("git remote host does not resolve");
        }
        return new GitDnsPin(host, port,
                List.copyOf(new ArrayList<>(texts)), now);
    }

    /** Pin for an IP-literal host: nothing to resolve or pin. */
    static GitDnsPin literal(String host, int port, Instant now) {
        return new GitDnsPin(host, port, List.of(), now);
    }

    String host() {
        return host;
    }

    int port() {
        return port;
    }

    /** True while the pin may still be consumed. */
    boolean fresh(Instant now) {
        return !consumed.get() && now.isBefore(expiresAt);
    }

    /**
     * Consume the pin for exactly one git spawn and return the
     * {@code http.curloptResolve} value
     * ({@code host:port:addr[,addr]}), or {@code null} for an
     * IP-literal host where no resolve entry applies. Reuse or
     * expiry fails closed; the caller must re-resolve.
     */
    String consume(Instant now) {
        if (!consumed.compareAndSet(false, true)) {
            throw invalid("git remote DNS pin was already used; "
                    + "retry the operation");
        }
        if (!now.isBefore(expiresAt)) {
            throw invalid("git remote DNS pin expired before git "
                    + "started; retry the operation");
        }
        if (addresses.isEmpty()) {
            return null;
        }
        return host + ":" + port + ":"
                + String.join(",", addresses);
    }

    /**
     * Canonical text from raw bytes only (no reverse lookup):
     * dotted quad for IPv4, compressed form for IPv6 (plain,
     * unbracketed — the {@code curloptResolve} grammar).
     */
    static String addressText(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return (bytes[0] & 0xff) + "." + (bytes[1] & 0xff)
                    + "." + (bytes[2] & 0xff) + "."
                    + (bytes[3] & 0xff);
        }
        if (bytes.length == 16) {
            try {
                return InetAddress.getByAddress(bytes)
                        .getHostAddress();
            } catch (UnknownHostException e) {
                throw invalid("git remote host resolves to an "
                        + "unusable address");
            }
        }
        throw invalid("git remote host resolves to an unusable "
                + "address");
    }

    /**
     * Plain {@link IllegalStateException}: this class adds no
     * cross-module coupling (architecture ratchet); callers in
     * {@link GovernanceService} / {@link GitAppService} convert
     * to their invalid/BLOCKED vocabulary.
     */
    private static IllegalStateException invalid(String message) {
        return new IllegalStateException(message);
    }
}
