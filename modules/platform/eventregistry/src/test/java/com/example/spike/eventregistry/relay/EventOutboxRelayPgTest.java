package com.example.spike.eventregistry.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.kernel.error.ApiException;

/**
 * PostgreSQL thật cho relay GĐ4 (T-OUT-01/02/04/05/07 + QA F1/F2/F3/
 * F8/F12): bỏ qua khi PG_TEST_URL chưa đặt, vd
 * PG_TEST_URL=jdbc:postgresql://127.0.0.1:18084/gd4b.
 * Schema riêng gd4b_test, migration V39+V40 áp từ file thật.
 * Kill tiến trình thật nằm ở EventRelayKillHarness (K1/K2/K3).
 */
class EventOutboxRelayPgTest {

    private static final String TENANT = "tenant-a";
    private static PGSimpleDataSource ds;
    private static JdbcTemplate jdbc;
    private static EventDeliveryRepository repository;
    private static EventInbox inbox;
    private static TransactionTemplate transactions;
    private static final AtomicInteger SEQ = new AtomicInteger();

    @BeforeAll
    static void setup() throws Exception {
        String url = System.getenv("PG_TEST_URL");
        assumeTrue(url != null && !url.isBlank(),
                "PG_TEST_URL not set; real-PostgreSQL test skipped");
        PGSimpleDataSource admin = new PGSimpleDataSource();
        admin.setUrl(url);
        admin.setUser(System.getenv().getOrDefault("PG_TEST_USER",
                "postgres"));
        admin.setPassword(System.getenv().getOrDefault(
                "PG_TEST_PASSWORD", ""));
        try (Connection conn = admin.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS gd4b_test CASCADE");
            st.execute("CREATE SCHEMA gd4b_test");
        }
        ds = new PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser(admin.getUser());
        ds.setPassword(admin.getPassword());
        ds.setCurrentSchema("gd4b_test");
        Path migrations = Path.of("../../../app/src/main/resources/db/"
                + "migration");
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            for (String file : java.util.List.of(
                    "V39__event_outbox.sql",
                    "V40__event_delivery_relay.sql")) {
                st.execute(Files.readString(
                        migrations.resolve(file)));
            }
            st.execute("create table relay_test_effect ("
                    + "event_id uuid primary key, note text)");
            // Mirror V94 pause table (claim excludes paused tenants).
            st.execute("create table event_relay_pause ("
                    + "tenant_id text primary key,"
                    + " paused boolean not null default false,"
                    + " updated_by text, reason text,"
                    + " updated_at timestamptz not null default now())");
        }
        jdbc = new JdbcTemplate(ds);
        repository = new EventDeliveryRepository(jdbc);
        DataSourceTransactionManager txManager =
                new DataSourceTransactionManager(ds);
        inbox = new EventInbox(jdbc, txManager);
        transactions = new TransactionTemplate(txManager);
    }

    @BeforeEach
    void clean() {
        jdbc.update("delete from event_delivery");
        jdbc.update("delete from event_inbox");
        jdbc.update("delete from relay_test_effect");
        // event_outbox is append-only (trigger): tests leave rows,
        // deliveries are what the relay sees.
    }

    // ---- helpers ----------------------------------------------------

    private record Seeded(UUID eventId, UUID deliveryId) {
    }

    private Seeded seed(String tenant, String consumerKey, String kind,
                        String orderingKey) {
        UUID eventId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        int seq = SEQ.incrementAndGet();
        jdbc.update("""
                insert into event_outbox (id, tenant_id, event_type,
                    aggregate_type_key, aggregate_id, aggregate_version,
                    correlation_id, actor_id, actor_source, payload,
                    payload_hash, occurred_at, created_at)
                values (?, ?, 'record.transitioned', 'leaveRequest',
                    ?, 1, ?, 'user-1', 'ui',
                    '{"toStatus":"APPROVED"}'::jsonb, 'sha256:test',
                    now(), now())
                """, eventId, tenant, UUID.randomUUID(),
                UUID.randomUUID());
        jdbc.update("""
                insert into event_delivery (id, event_id, tenant_id,
                    consumer_key, consumer_kind, ordering_key, status,
                    next_attempt_at, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, 'PENDING', now(),
                    now() + (? * interval '1 millisecond'), now())
                """, deliveryId, eventId, tenant, consumerKey, kind,
                orderingKey, seq);
        return new Seeded(eventId, deliveryId);
    }

    private EventRelayProperties properties(String instance) {
        EventRelayProperties props = new EventRelayProperties();
        props.setEnabled(true);
        props.setInstanceId(instance);
        props.setBatchSize(50);
        props.setLeaseSeconds(60);
        props.setMaxAttempts(8);
        props.setBackoffBaseSeconds(0);
        props.setBackoffCapSeconds(0);
        return props;
    }

    /** Automation-style consumer: effect inside inbox transaction. */
    private EventDeliveryHandler effectHandler(AtomicInteger runs) {
        return new EventDeliveryHandler() {
            @Override
            public String consumerKind() {
                return RelayConstants.KIND_AUTOMATION;
            }

            @Override
            public void handle(DeliveryContext delivery) {
                inbox.processOnce(delivery.tenantId(),
                        delivery.consumerKey(), delivery.eventId(), () -> {
                            runs.incrementAndGet();
                            jdbc.update("insert into relay_test_effect"
                                    + " (event_id, note) values (?, ?)",
                                    delivery.eventId(), "effect");
                            return "effect:" + delivery.eventId();
                        });
            }
        };
    }

    private String status(UUID deliveryId) {
        return jdbc.queryForObject(
                "select status from event_delivery where id = ?",
                String.class, deliveryId);
    }

    private int attempts(UUID deliveryId) {
        return jdbc.queryForObject(
                "select attempts from event_delivery where id = ?",
                Integer.class, deliveryId);
    }

    private int effectCount(UUID eventId) {
        return jdbc.queryForObject(
                "select count(*) from relay_test_effect"
                        + " where event_id = ?",
                Integer.class, eventId);
    }

    private void expireLease(UUID deliveryId) {
        jdbc.update("update event_delivery"
                + " set lease_until = now() - interval '1 second'"
                + " where id = ?", deliveryId);
    }

    // ---- K1: kill between source commit and relay -------------------

    @Test
    void committedIntentSurvivesRelayAbsenceAndDeliversOnce() {
        // Intent commits with no relay running (process killed after
        // commit, before relay). A later relay must deliver it.
        Seeded seeded = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION, null);
        AtomicInteger runs = new AtomicInteger();
        EventOutboxRelay relay = new EventOutboxRelay(
                properties("relay-1"), repository,
                List.of(effectHandler(runs)));
        assertEquals(1, relay.runOnce());
        assertEquals("SENT", status(seeded.deliveryId()));
        assertEquals(1, effectCount(seeded.eventId()));
        // Second pass: nothing due, effect not repeated.
        assertEquals(0, relay.runOnce());
        assertEquals(1, runs.get());
    }

    @Test
    void rolledBackIntentNeverDelivers() {
        AtomicInteger runs = new AtomicInteger();
        transactions.executeWithoutResult(status -> {
            seed(TENANT, "automation:notify",
                    RelayConstants.KIND_AUTOMATION, null);
            status.setRollbackOnly();
        });
        EventOutboxRelay relay = new EventOutboxRelay(
                properties("relay-1"), repository,
                List.of(effectHandler(runs)));
        assertEquals(0, relay.runOnce());
        assertEquals(0, runs.get());
    }

    // ---- K2: kill after send, before mark SENT -> replay dedup ------

    @Test
    void crashAfterEffectBeforeMarkSentReplaysWithoutDuplicateEffect() {
        Seeded seeded = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION, null);
        AtomicInteger runs = new AtomicInteger();
        EventDeliveryHandler handler = effectHandler(runs);
        // Relay A claims and the consumer effect commits, then A is
        // killed before marking SENT.
        List<DeliveryContext> claimed = repository.claimBatch("relay-A",
                10, 60);
        assertEquals(1, claimed.size());
        handler.handle(claimed.get(0));
        assertEquals(1, effectCount(seeded.eventId()));
        assertEquals("SENDING", status(seeded.deliveryId()));
        // Lease expires; relay B reclaims and redelivers same eventId.
        expireLease(seeded.deliveryId());
        EventOutboxRelay relayB = new EventOutboxRelay(
                properties("relay-B"), repository, List.of(handler));
        assertEquals(1, relayB.runOnce());
        assertEquals("SENT", status(seeded.deliveryId()));
        assertEquals(2, attempts(seeded.deliveryId()));
        assertEquals(1, runs.get(), "effect must run exactly once");
        assertEquals(1, effectCount(seeded.eventId()));
    }

    // ---- F1: FAILED predecessor blocks per-aggregate order ----------

    @Test
    void failedPredecessorBlocksSameRecordUntilSkip() {
        String ordering = UUID.randomUUID().toString();
        Seeded first = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION, ordering);
        Seeded second = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION, ordering);
        Seeded otherRecord = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION,
                UUID.randomUUID().toString());
        AtomicInteger runs = new AtomicInteger();
        EventDeliveryHandler poisonFirst = new EventDeliveryHandler() {
            @Override
            public String consumerKind() {
                return RelayConstants.KIND_AUTOMATION;
            }

            @Override
            public void handle(DeliveryContext delivery) {
                if (delivery.eventId().equals(first.eventId())) {
                    throw new DeliveryFailure.Permanent("poison");
                }
                effectHandler(runs).handle(delivery);
            }
        };
        EventOutboxRelay relay = new EventOutboxRelay(
                properties("relay-1"), repository, List.of(poisonFirst));
        relay.runOnce();
        assertEquals("FAILED", status(first.deliveryId()));
        assertEquals("SENT", status(otherRecord.deliveryId()),
                "other records keep flowing");
        assertEquals("PENDING", status(second.deliveryId()),
                "F1: FAILED predecessor must block n+1, not overtake");
        assertEquals(0, effectCount(second.eventId()));
        // Ops skip with reason unblocks the record queue.
        new EventDeliveryOpsService(repository).skip(TENANT,
                first.deliveryId(), "ops-1", "poison payload, ticket 42");
        assertEquals(1, relay.runOnce());
        assertEquals("SENT", status(second.deliveryId()));
        assertEquals(1, effectCount(second.eventId()));
    }

    // ---- F2: crash-loop burns attempts at claim, reaches DLQ --------

    @Test
    void crashLoopReachesDlqWithoutHandlerEverReturning() {
        Seeded seeded = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION, null);
        EventRelayProperties props = properties("relay-1");
        props.setMaxAttempts(3);
        AtomicInteger runs = new AtomicInteger();
        EventOutboxRelay relay = new EventOutboxRelay(props, repository,
                List.of(effectHandler(runs)));
        // Three claims whose owner dies before any result is recorded.
        for (int i = 1; i <= 3; i++) {
            List<DeliveryContext> claimed = repository.claimBatch(
                    "relay-dying", 10, 60);
            assertEquals(1, claimed.size(), "claim " + i);
            assertEquals(i, claimed.get(0).attempt(),
                    "attempts burn at claim time (F2)");
            expireLease(seeded.deliveryId());
            repository.reclaimExpiredLeases(3);
        }
        assertEquals("FAILED", status(seeded.deliveryId()));
        String error = jdbc.queryForObject(
                "select last_error from event_delivery where id = ?",
                String.class, seeded.deliveryId());
        assertTrue(error != null && error.startsWith("crashLoop"),
                "DLQ reason must name the crash loop: " + error);
        assertEquals(0, relay.runOnce(), "DLQ row is not redelivered");
        assertEquals(0, runs.get());
    }

    @Test
    void transientFailureBacksOffThenDlqAtMaxAttempts() {
        Seeded seeded = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION, null);
        EventRelayProperties props = properties("relay-1");
        props.setMaxAttempts(2);
        props.setBackoffBaseSeconds(30);
        props.setBackoffCapSeconds(300);
        EventDeliveryHandler alwaysTransient = new EventDeliveryHandler() {
            @Override
            public String consumerKind() {
                return RelayConstants.KIND_AUTOMATION;
            }

            @Override
            public void handle(DeliveryContext delivery) {
                throw new DeliveryFailure.Transient("downstream down");
            }
        };
        EventOutboxRelay relay = new EventOutboxRelay(props, repository,
                List.of(alwaysTransient));
        assertEquals(0, relay.runOnce());
        assertEquals("PENDING", status(seeded.deliveryId()));
        assertEquals(1, attempts(seeded.deliveryId()));
        Long delaySeconds = jdbc.queryForObject(
                "select extract(epoch from next_attempt_at - now())"
                        + "::bigint from event_delivery where id = ?",
                Long.class, seeded.deliveryId());
        assertTrue(delaySeconds >= 25 && delaySeconds <= 40,
                "backoff ~30s + jitter, got " + delaySeconds);
        // Make due, second claim exhausts attempts -> FAILED.
        jdbc.update("update event_delivery set next_attempt_at = now()"
                + " where id = ?", seeded.deliveryId());
        assertEquals(0, relay.runOnce());
        assertEquals("FAILED", status(seeded.deliveryId()));
        assertEquals(2, attempts(seeded.deliveryId()));
    }

    // ---- claim contention -------------------------------------------

    @Test
    void twoRelaysClaimDisjointDeliveries() throws Exception {
        Set<UUID> seeded = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            seeded.add(seed(TENANT, "automation:notify",
                    RelayConstants.KIND_AUTOMATION, null).deliveryId());
        }
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<List<DeliveryContext>> a = pool.submit(
                    () -> repository.claimBatch("relay-A", 50, 60));
            Future<List<DeliveryContext>> b = pool.submit(
                    () -> repository.claimBatch("relay-B", 50, 60));
            Set<UUID> claimedA = new HashSet<>();
            a.get().forEach(d -> claimedA.add(d.deliveryId()));
            Set<UUID> claimedB = new HashSet<>();
            b.get().forEach(d -> claimedB.add(d.deliveryId()));
            Set<UUID> overlap = new HashSet<>(claimedA);
            overlap.retainAll(claimedB);
            assertTrue(overlap.isEmpty(),
                    "no delivery claimed by two relays: " + overlap);
            Set<UUID> union = new HashSet<>(claimedA);
            union.addAll(claimedB);
            assertEquals(seeded, union);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void lostLeaseCannotMarkSentOverNewOwner() {
        Seeded seeded = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION, null);
        repository.claimBatch("relay-A", 10, 60);
        expireLease(seeded.deliveryId());
        repository.reclaimExpiredLeases(8);
        repository.claimBatch("relay-B", 10, 60);
        assertFalse(repository.markSent(seeded.deliveryId(), "relay-A"),
                "stale owner must not overwrite the new lease");
        assertTrue(repository.markSent(seeded.deliveryId(), "relay-B"));
        assertEquals("SENT", status(seeded.deliveryId()));
    }

    // ---- inbox concurrency (F8/F12) ----------------------------------

    @Test
    void concurrentInboxDuplicatesRunEffectOnce() throws Exception {
        UUID eventId = UUID.randomUUID();
        AtomicInteger runs = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<EventInbox.ProcessResult>> futures =
                    new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> inbox.processOnce(TENANT,
                        "automation:notify", eventId, () -> {
                            runs.incrementAndGet();
                            jdbc.update("insert into relay_test_effect"
                                    + " (event_id, note) values (?, ?)",
                                    eventId, "once");
                            return "effect:1";
                        })));
            }
            long duplicates = 0;
            for (Future<EventInbox.ProcessResult> future : futures) {
                EventInbox.ProcessResult result = future.get();
                assertEquals("effect:1", result.resultRef());
                if (result.duplicate()) {
                    duplicates++;
                }
            }
            assertEquals(3, duplicates);
            assertEquals(1, runs.get());
            assertEquals(1, effectCount(eventId));
        } finally {
            pool.shutdownNow();
        }
        // Same consumer_key + event in another tenant is independent.
        EventInbox.ProcessResult otherTenant = inbox.processOnce(
                "tenant-b", "automation:notify", eventId, () -> "effect:2");
        assertFalse(otherTenant.duplicate());
    }

    // ---- ops replay/skip (F3/F12) ------------------------------------

    @Test
    void replayKeepsEventIdAndCrossTenantIs404() {
        Seeded seeded = seed(TENANT, "automation:notify",
                RelayConstants.KIND_AUTOMATION, null);
        AtomicInteger runs = new AtomicInteger();
        EventOutboxRelay relay = new EventOutboxRelay(
                properties("relay-1"), repository,
                List.of(effectHandler(runs)));
        assertEquals(1, relay.runOnce());
        EventDeliveryOpsService ops = new EventDeliveryOpsService(
                repository);
        ApiException crossTenant = assertThrows(ApiException.class,
                () -> ops.replay("tenant-b", seeded.deliveryId(), "ops",
                        "retry"));
        assertEquals(404, crossTenant.getStatus());
        assertEquals(EventDeliveryOpsService.DELIVERY_NOT_FOUND,
                crossTenant.getErrorCode());
        EventDeliveryOpsService.ReplayResult result = ops.replay(TENANT,
                seeded.deliveryId(), "ops-1", "verify dedup");
        assertTrue(result.mayBeDedupedByInbox());
        assertEquals("PENDING", status(seeded.deliveryId()));
        assertEquals(0, attempts(seeded.deliveryId()));
        // Replay redelivers the same eventId; inbox absorbs it.
        assertEquals(1, relay.runOnce());
        assertEquals(1, runs.get(), "replay must not re-run the effect");
        assertEquals(1, effectCount(seeded.eventId()));
    }

    @Test
    void externalCallReplayIsForbidden() {
        Seeded seeded = seed(TENANT, "externalCall:erp",
                RelayConstants.KIND_EXTERNAL_CALL, null);
        jdbc.update("update event_delivery set status = 'FAILED'"
                + " where id = ?", seeded.deliveryId());
        EventDeliveryOpsService ops = new EventDeliveryOpsService(
                repository);
        ApiException forbidden = assertThrows(ApiException.class,
                () -> ops.replay(TENANT, seeded.deliveryId(), "ops",
                        "retry"));
        assertEquals(409, forbidden.getStatus());
        assertEquals("FAILED", status(seeded.deliveryId()));
    }

    @Test
    void unknownConsumerKindGoesToDlqNotSilentDrop() {
        Seeded seeded = seed(TENANT, "mystery:thing", "mysteryKind",
                null);
        EventOutboxRelay relay = new EventOutboxRelay(
                properties("relay-1"), repository, List.of());
        assertEquals(0, relay.runOnce());
        assertEquals("FAILED", status(seeded.deliveryId()));
    }
}
