package com.example.spike.identity.saml;

import java.time.Duration;
import java.time.Instant;

import com.example.spike.identity.session.ClusterSessionStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Replay/correlation store backed by the cluster session store (JDBC
 * by default): AuthnRequest IDs issued by any node (InResponseTo
 * checking) and assertion IDs already consumed (a re-posted assertion
 * is rejected cluster-wide until its NotOnOrAfter passes). Entries
 * expire and are cleaned up periodically.
 */
@Component
public class SamlReplayCache {

    static final Duration REQUEST_TTL = Duration.ofMinutes(10);
    private static final String KIND_REQUEST = "REQUEST";

    private final ClusterSessionStore store;

    public SamlReplayCache() {
        this(new ClusterSessionStore());
    }

    @Autowired
    public SamlReplayCache(ClusterSessionStore store) {
        this.store = store;
    }

    public void rememberIssuedRequest(String requestId, Instant now) {
        store.rememberReplay(KIND_REQUEST, requestId, now.plus(REQUEST_TTL));
    }

    /** True (and consumes the ID) when a node issued the request. */
    public boolean consumeIssuedRequest(String requestId, Instant now) {
        return store.consumeReplay(KIND_REQUEST, requestId, now);
    }

    public boolean wasIssued(String requestId, Instant now) {
        return store.replayExists(KIND_REQUEST, requestId, now);
    }

    /**
     * Records an assertion ID until {@code validUntil}.
     *
     * @return false when the same assertion was already consumed (replay)
     */
    public boolean consumeAssertion(String assertionId, Instant validUntil,
                                    Instant now) {
        return store.consumeAssertion(assertionId,
                validUntil != null ? validUntil : now.plus(REQUEST_TTL), now);
    }
}
