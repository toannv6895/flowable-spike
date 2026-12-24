package com.example.spike.governance.application;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.example.spike.design.api.DesignException;
import com.example.spike.governance.api.GovernanceConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Multi-instance claim lock for git operations on one app
 * (design 2026-12-24 §4.1/§4.2): push/pull/restore/commit/
 * PR-create/promote for the same {@code tenant|workspace|app}
 * serialise across instances through the {@code gov_git_claim}
 * row. Acquiring is insert-or-reclaim-expired, both atomic in
 * the database; a live claim held by another operation is a
 * 409, never a queue. The claim expires after a bounded TTL
 * (git timeout plus margin) so a crashed holder cannot wedge
 * the app, and release only deletes the caller's own claim.
 * No DB transaction or connection is held while git runs.
 *
 * <p>Reentrant per thread: PR-create with {@code pushFirst}
 * holds the claim while the push path re-acquires it.
 */
@Component
public class GitOperationClaim {

    static final Duration TTL = Duration.ofSeconds(300);

    private final JdbcTemplate jdbc;
    private final ThreadLocal<Map<String, Hold>> holds =
            ThreadLocal.withInitial(HashMap::new);
    /** In-memory fallback for unit fixtures without a DB. */
    private final Map<String, Hold> memory = new HashMap<>();

    private record Hold(String owner, Instant expiresAt,
                        int count) {
        Hold inc() {
            return new Hold(owner, expiresAt, count + 1);
        }

        Hold dec() {
            return new Hold(owner, expiresAt, count - 1);
        }
    }

    @Autowired
    public GitOperationClaim(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Fixture constructor: in-memory claims only. */
    GitOperationClaim() {
        this.jdbc = null;
    }

    /** Claim handle; close releases (idempotent). */
    public final class Claim implements AutoCloseable {
        private final String key;
        private boolean closed;

        private Claim(String key) {
            this.key = key;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                release(key);
            }
        }
    }

    public Claim acquire(String tenant, String workspace,
                         String appKey) {
        return acquireKey(tenant + "|" + workspace + "|" + appKey);
    }

    /**
     * Claim under a caller prefix (cross-instance promotion
     * apply/rollback serialise among themselves without
     * blocking unrelated git operations on the same app).
     */
    public Claim acquirePrefixed(String prefix, String tenant,
                                 String workspace, String appKey) {
        return acquireKey(prefix + "|" + tenant + "|" + workspace
                + "|" + appKey);
    }

    private Claim acquireKey(String key) {
        Map<String, Hold> held = holds.get();
        Hold current = held.get(key);
        if (current != null) {
            held.put(key, current.inc());
            return new Claim(key);
        }
        String owner = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(TTL);
        if (!tryClaim(key, owner, expiresAt)) {
            throw new DesignException(
                    GovernanceConstants.ERR_CONFLICT, 409,
                    "Another operation is in progress for "
                            + "this app");
        }
        held.put(key, new Hold(owner, expiresAt, 1));
        return new Claim(key);
    }

    private boolean tryClaim(String key, String owner,
                             Instant expiresAt) {
        if (jdbc == null) {
            synchronized (memory) {
                Hold existing = memory.get(key);
                if (existing != null
                        && existing.expiresAt()
                                .isAfter(Instant.now())) {
                    return false;
                }
                memory.put(key, new Hold(owner, expiresAt, 1));
                return true;
            }
        }
        try {
            jdbc.update("insert into gov_git_claim "
                            + "(claim_key, owner, expires_at) "
                            + "values (?, ?, ?)",
                    key, owner, Timestamp.from(expiresAt));
            return true;
        } catch (DuplicateKeyException duplicate) {
            int reclaimed = jdbc.update(
                    "update gov_git_claim set owner = ?, "
                            + "expires_at = ? where claim_key = ? "
                            + "and expires_at < ?",
                    owner, Timestamp.from(expiresAt), key,
                    Timestamp.from(Instant.now()));
            return reclaimed == 1;
        }
    }

    private void release(String key) {
        Map<String, Hold> held = holds.get();
        Hold current = held.get(key);
        if (current == null) {
            return;
        }
        if (current.count() > 1) {
            held.put(key, current.dec());
            return;
        }
        held.remove(key);
        if (jdbc == null) {
            synchronized (memory) {
                Hold existing = memory.get(key);
                if (existing != null
                        && existing.owner()
                                .equals(current.owner())) {
                    memory.remove(key);
                }
            }
            return;
        }
        jdbc.update("delete from gov_git_claim "
                        + "where claim_key = ? and owner = ?",
                key, current.owner());
    }
}
