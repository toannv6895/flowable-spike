package com.example.spike.eventregistry.relay;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * Real-process kill/restart/replay harness (K1/K2), driven by
 * tools/qa/event-relay-kill-test.sh against a throwaway PostgreSQL.
 * Modes:
 * <ul>
 *   <li>{@code setup <migration.sql>} — fresh schema, apply V39+V40,
 *       commit one intent+delivery (source commit), print ids. No
 *       relay runs: this is "killed between commit and relay".</li>
 *   <li>{@code send-hang} — claim with a 2s lease, run the consumer
 *       effect through the inbox (commits), print EFFECT_COMMITTED,
 *       then hang. The script kill -9s this process before SENT is
 *       marked: "killed after send, before mark".</li>
 *   <li>{@code relay-once} — a fresh relay process reclaims the
 *       expired lease and redelivers; inbox dedup must absorb it.</li>
 *   <li>{@code verify} — print effect count, delivery status and
 *       attempts for assertions.</li>
 * </ul>
 * Env: PG_TEST_URL / PG_TEST_USER / PG_TEST_PASSWORD.
 */
public final class EventRelayKillHarness {

    private static final String TENANT = "tenant-a";
    private static final String CONSUMER = "automation:notify";

    private EventRelayKillHarness() {
    }

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        PGSimpleDataSource ds = dataSource("gd4b_kill");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        EventDeliveryRepository repository =
                new EventDeliveryRepository(jdbc);
        EventInbox inbox = new EventInbox(jdbc,
                new DataSourceTransactionManager(ds));
        switch (mode) {
            case "setup" -> setup(ds, jdbc, Path.of(args[1]));
            case "send-hang" -> sendHang(jdbc, repository, inbox);
            case "relay-once" -> relayOnce(jdbc, repository, inbox);
            case "verify" -> verify(jdbc);
            default -> throw new IllegalArgumentException(mode);
        }
    }

    private static PGSimpleDataSource dataSource(String schema) {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(System.getenv("PG_TEST_URL"));
        ds.setUser(System.getenv().getOrDefault("PG_TEST_USER",
                "postgres"));
        ds.setPassword(System.getenv().getOrDefault("PG_TEST_PASSWORD",
                ""));
        ds.setCurrentSchema(schema);
        return ds;
    }

    private static void setup(PGSimpleDataSource ds, JdbcTemplate jdbc,
                              Path migration) throws Exception {
        PGSimpleDataSource admin = dataSource("public");
        try (Connection conn = admin.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS gd4b_kill CASCADE");
            st.execute("CREATE SCHEMA gd4b_kill");
        }
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            st.execute(Files.readString(migration));
            st.execute("create table relay_test_effect ("
                    + "event_id uuid primary key, note text)");
        }
        UUID eventId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        jdbc.update("""
                insert into event_outbox (id, tenant_id, event_type,
                    aggregate_type_key, aggregate_id, aggregate_version,
                    correlation_id, actor_id, actor_source, payload,
                    payload_hash, occurred_at, created_at)
                values (?, ?, 'record.transitioned', 'leaveRequest',
                    ?, 1, ?, 'user-1', 'ui',
                    '{"toStatus":"APPROVED"}'::jsonb, 'sha256:test',
                    now(), now())
                """, eventId, TENANT, UUID.randomUUID(),
                UUID.randomUUID());
        jdbc.update("""
                insert into event_delivery (id, event_id, tenant_id,
                    consumer_key, consumer_kind, ordering_key, status)
                values (?, ?, ?, ?, 'automation', null, 'PENDING')
                """, deliveryId, eventId, TENANT, CONSUMER);
        System.out.println("EVENT_ID=" + eventId);
        System.out.println("DELIVERY_ID=" + deliveryId);
        System.out.println("SETUP_COMMITTED");
    }

    private static EventDeliveryHandler effectHandler(JdbcTemplate jdbc,
                                                      EventInbox inbox) {
        return new EventDeliveryHandler() {
            @Override
            public String consumerKind() {
                return RelayConstants.KIND_AUTOMATION;
            }

            @Override
            public void handle(DeliveryContext delivery) {
                EventInbox.ProcessResult result = inbox.processOnce(
                        delivery.tenantId(), delivery.consumerKey(),
                        delivery.eventId(), () -> {
                            jdbc.update("insert into relay_test_effect"
                                    + " (event_id, note) values (?, ?)",
                                    delivery.eventId(), "effect");
                            return "effect:" + delivery.eventId();
                        });
                System.out.println(result.duplicate()
                        ? "EFFECT_DEDUPED" : "EFFECT_COMMITTED");
                System.out.flush();
            }
        };
    }

    private static void sendHang(JdbcTemplate jdbc,
                                 EventDeliveryRepository repository,
                                 EventInbox inbox) throws Exception {
        List<DeliveryContext> claimed = repository.claimBatch(
                "relay-doomed", 10, 2);
        if (claimed.size() != 1) {
            throw new IllegalStateException(
                    "expected 1 claim, got " + claimed.size());
        }
        effectHandler(jdbc, inbox).handle(claimed.get(0));
        // Effect committed, SENT not marked: hang until kill -9.
        System.out.println("HANGING_BEFORE_MARK_SENT");
        System.out.flush();
        Thread.sleep(600_000);
    }

    private static void relayOnce(JdbcTemplate jdbc,
                                  EventDeliveryRepository repository,
                                  EventInbox inbox) {
        EventRelayProperties props = new EventRelayProperties();
        props.setEnabled(true);
        props.setInstanceId("relay-restarted");
        props.setMaxAttempts(8);
        EventOutboxRelay relay = new EventOutboxRelay(props, repository,
                List.of(effectHandler(jdbc, inbox)));
        int sent = relay.runOnce();
        System.out.println("RELAY_SENT=" + sent);
    }

    private static void verify(JdbcTemplate jdbc) {
        Integer effects = jdbc.queryForObject(
                "select count(*) from relay_test_effect", Integer.class);
        String status = jdbc.queryForObject(
                "select status from event_delivery", String.class);
        Integer attempts = jdbc.queryForObject(
                "select attempts from event_delivery", Integer.class);
        Integer inboxRows = jdbc.queryForObject(
                "select count(*) from event_inbox", Integer.class);
        System.out.println("EFFECT_COUNT=" + effects);
        System.out.println("DELIVERY_STATUS=" + status);
        System.out.println("DELIVERY_ATTEMPTS=" + attempts);
        System.out.println("INBOX_ROWS=" + inboxRows);
    }
}
