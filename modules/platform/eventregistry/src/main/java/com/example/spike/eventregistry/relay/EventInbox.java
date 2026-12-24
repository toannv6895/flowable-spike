package com.example.spike.eventregistry.relay;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Consumer-side dedup: exactly-once <em>effect</em> per
 * (tenant, consumer, event) on top of at-least-once delivery
 * (design 02 section 3.4, E5; QA F8/F12).
 *
 * <p>The inbox row is inserted in the same transaction that runs the
 * effect and commits with it. Crash before commit: both roll back,
 * redelivery runs the effect. Crash after commit but before the
 * relay marks SENT: redelivery hits the inbox PK and returns the
 * recorded {@code resultRef} without re-running the effect.
 * Concurrent duplicates serialise on the PK: the loser's insert
 * waits for the winner's commit, then observes the conflict.
 *
 * <p>Contract for effect authors: the effect must write through the
 * same datasource/transaction (JdbcTemplate/JPA on the app
 * transaction manager). Effects outside that transaction (engine
 * signal, HTTP call) are NOT covered by this guarantee — those kinds
 * declare at-least-once plus receiver dedup on eventId (F8).
 */
@Component
public class EventInbox {

    /** Outcome of {@link #processOnce}. */
    public record ProcessResult(boolean duplicate, String resultRef) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public EventInbox(JdbcTemplate jdbc,
                      PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * Run {@code effect} at most once for this event. The supplier
     * returns a result reference (execution id, journal id, ...) that
     * is stored on the inbox row and handed back on duplicates. If
     * the effect throws, the whole transaction — inbox row included —
     * rolls back, so a later redelivery may retry.
     */
    public ProcessResult processOnce(String tenantId, String consumerKey,
                                     UUID eventId,
                                     Supplier<String> effect) {
        return transactions.execute(status -> {
            int inserted = jdbc.update("""
                    insert into event_inbox
                        (tenant_id, consumer_key, event_id)
                    values (?, ?, ?)
                    on conflict (tenant_id, consumer_key, event_id)
                    do nothing
                    """, tenantId, consumerKey, eventId);
            if (inserted == 0) {
                return new ProcessResult(true,
                        resultRef(tenantId, consumerKey, eventId));
            }
            String resultRef = effect.get();
            jdbc.update("""
                    update event_inbox set result_ref = ?
                     where tenant_id = ? and consumer_key = ?
                       and event_id = ?
                    """, resultRef, tenantId, consumerKey, eventId);
            return new ProcessResult(false, resultRef);
        });
    }

    /** True when this consumer already processed the event. */
    public boolean alreadyProcessed(String tenantId, String consumerKey,
                                    UUID eventId) {
        Integer count = jdbc.queryForObject("""
                select count(*) from event_inbox
                 where tenant_id = ? and consumer_key = ? and event_id = ?
                """, Integer.class, tenantId, consumerKey, eventId);
        return count != null && count > 0;
    }

    private String resultRef(String tenantId, String consumerKey,
                             UUID eventId) {
        List<String> refs = jdbc.query("""
                select result_ref from event_inbox
                 where tenant_id = ? and consumer_key = ? and event_id = ?
                """, (rs, row) -> rs.getString("result_ref"),
                tenantId, consumerKey, eventId);
        return refs.isEmpty() ? null : refs.get(0);
    }
}
