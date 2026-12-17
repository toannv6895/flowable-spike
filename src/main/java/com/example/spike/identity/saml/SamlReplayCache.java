package com.example.spike.identity.saml;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * In-memory replay/correlation store: AuthnRequest IDs this node issued
 * (for InResponseTo checking) and assertion IDs already consumed (a
 * re-posted assertion is rejected until its NotOnOrAfter passes).
 *
 * <p>Single-node only — a multi-node deployment needs a shared store
 * (documented partial in docs/identity-saml-status.md); entries expire so
 * the maps stay bounded by login rate, not by uptime.
 */
@Component
public class SamlReplayCache {

    static final Duration REQUEST_TTL = Duration.ofMinutes(10);

    private final Map<String, Instant> issuedRequests = new ConcurrentHashMap<>();
    private final Map<String, Instant> consumedAssertions =
            new ConcurrentHashMap<>();

    public void rememberIssuedRequest(String requestId, Instant now) {
        purge(issuedRequests, now);
        issuedRequests.put(requestId, now.plus(REQUEST_TTL));
    }

    /** True (and consumes the ID) when this node issued the request. */
    public boolean consumeIssuedRequest(String requestId, Instant now) {
        if (requestId == null) {
            return false;
        }
        Instant expiry = issuedRequests.remove(requestId);
        return expiry != null && expiry.isAfter(now);
    }

    public boolean wasIssued(String requestId, Instant now) {
        Instant expiry = requestId == null ? null : issuedRequests.get(requestId);
        return expiry != null && expiry.isAfter(now);
    }

    /**
     * Records an assertion ID until {@code validUntil}.
     *
     * @return false when the same assertion was already consumed (replay)
     */
    public boolean consumeAssertion(String assertionId, Instant validUntil,
                                    Instant now) {
        if (assertionId == null) {
            return true;
        }
        purge(consumedAssertions, now);
        Instant previous = consumedAssertions.putIfAbsent(assertionId,
                validUntil != null ? validUntil : now.plus(REQUEST_TTL));
        return previous == null || !previous.isAfter(now);
    }

    private void purge(Map<String, Instant> map, Instant now) {
        if (map.size() < 1024) {
            return;
        }
        map.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));
    }
}
