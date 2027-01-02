package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.PayloadField;
import com.example.spike.eventregistry.relay.EventOutboxRelay;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.http.MediaType;
import org.junit.jupiter.api.BeforeEach;

/**
 * Q5-6/7/8: relay bat that tren PostgreSQL that (Flyway V94) +
 * Kafka/RabbitMQ Docker loopback. Outbox -> delivery -> relay ->
 * broker -> inbound consumer -> audit/inbox; gui trung dedup chi
 * xu ly mot lan; V94 unique dedup o muc DB.
 * Chay: Q5_PG_PASSWORD=... Q5_RABBIT_PASSWORD=... mvn test
 *   -Dtest=Q5RelayBrokerPgTest -Dspike.q5.pg=true
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "spike.q5.pg", matches = "true")
class Q5RelayBrokerPgTest {

    private static final String TENANT = "QA-Q5-20270102";
    private static final String EVENT = "q5RelayEvent";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty(
                "spike.q5.pg.url",
                "jdbc:postgresql://127.0.0.1:15486/q5"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password",
                () -> System.getenv("Q5_PG_PASSWORD"));
        registry.add("spring.datasource.driver-class-name",
                () -> "org.postgresql.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.database-platform",
                () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.locations",
                () -> "classpath:db/migration");
        registry.add("spike.event-relay.enabled", () -> "true");
        registry.add("spike.event-relay.poll-ms", () -> "60000");
        registry.add("spike.eventregistry.kafka.enabled", () -> "true");
        registry.add("spike.eventregistry.kafka.bootstrap-servers",
                () -> "127.0.0.1:19092");
        registry.add("spike.eventregistry.rabbit.enabled", () -> "true");
        registry.add("spike.eventregistry.rabbit.host", () -> "127.0.0.1");
        registry.add("spike.eventregistry.rabbit.port", () -> "5672");
        registry.add("spike.eventregistry.rabbit.username", () -> "q5");
        registry.add("spike.eventregistry.rabbit.password-secret",
                () -> "secret://q5-rabbit-password");
        registry.add("spike.eventregistry.secrets.q5-rabbit-password",
                () -> System.getenv("Q5_RABBIT_PASSWORD"));
    }

    @Autowired private EventDefinitionService eventService;
    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;
    @Autowired private EventOutboxRelay relay;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private void deployEvent() {
        eventService.deploy(TENANT, new EventDefinition(EVENT, "Q5 Relay",
                "Q5 relay proof", TENANT, null,
                List.of(
                        new PayloadField("loanId", "string", false, true,
                                false, null, false),
                        new PayloadField("approvedBy", "string", false,
                                false, false, null, false),
                        new PayloadField("amount", "double", false, false,
                                false, null, false)),
                null, null));
    }

    private ChannelDefinition channel(String key, String direction,
                                      String type, String destination,
                                      Map<String, String> options) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction,
                type, EVENT, destination, "json", null, null, null, null,
                List.of(), "none", null, null, options, null, null);
    }

    private record Seeded(UUID eventId, UUID deliveryId) {
    }

    private Seeded seedDelivery(String consumerKey, String loanId) {
        UUID eventId = UUID.randomUUID();
        UUID deliveryId = UUID.randomUUID();
        jdbc.update("""
                insert into event_outbox (id, tenant_id, event_type,
                    aggregate_type_key, aggregate_id, aggregate_version,
                    correlation_id, actor_id, actor_source, payload,
                    payload_hash, occurred_at, created_at)
                values (?, ?, 'record.transitioned', 'loan', ?, 1, ?,
                    'q5-test', 'api',
                    cast(? as jsonb), 'sha256:q5', now(), now())
                """, eventId, TENANT, UUID.randomUUID(),
                UUID.randomUUID(),
                "{\"loanId\":\"" + loanId
                        + "\",\"approvedBy\":\"q5\",\"amount\":3000.0}");
        jdbc.update("""
                insert into event_delivery (id, event_id, tenant_id,
                    consumer_key, consumer_kind, status, next_attempt_at,
                    created_at, updated_at)
                values (?, ?, ?, ?, 'eventRegistry', 'PENDING', now(),
                    now(), now())
                """, deliveryId, eventId, TENANT, consumerKey);
        return new Seeded(eventId, deliveryId);
    }

    private String deliveryStatus(UUID deliveryId) {
        return jdbc.queryForObject(
                "select status from event_delivery where id = ?",
                String.class, deliveryId);
    }

    private long auditCount(String status, String dedupKey) {
        Long n = jdbc.queryForObject("""
                select count(*) from event_instance_audit
                 where tenant_id = ? and status = ? and dedup_key = ?
                """, Long.class, TENANT, status, dedupKey);
        return n == null ? 0 : n;
    }

    private void awaitBrokerReceived(String loanId) throws Exception {
        long deadline = System.currentTimeMillis() + 90_000;
        while (System.currentTimeMillis() < deadline) {
            Long n = jdbc.queryForObject("""
                    select count(*) from event_instance_audit
                     where tenant_id = ? and status = 'RECEIVED'
                       and source = 'broker'
                       and payload_json like ?
                    """, Long.class, TENANT, "%" + loanId + "%");
            if (n != null && n >= 1) {
                return;
            }
            Thread.sleep(500);
        }
        throw new AssertionError("No broker RECEIVED audit for " + loanId);
    }

    @Test
    void relayKafkaOutboxToBrokerInboxDedupOnce() throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String topic = "q5-relay-kafka-" + suffix;
        assertThat(channelService.deploy(TENANT,
                channel("q5RelayKafkaIn" + suffix, "inbound", "kafka",
                        topic, Map.of("concurrency", "1",
                                "groupId", "q5-relay-" + suffix)))
                .engineStatus()).isEqualTo("DEPLOYED");
        assertThat(channelService.deploy(TENANT,
                channel("q5RelayKafkaOut" + suffix, "outbound", "kafka",
                        topic, Map.of("recordKeyField", "loanId")))
                .engineStatus()).isEqualTo("DEPLOYED");

        String loanId = "L-Q5RK-" + UUID.randomUUID();
        Seeded seeded = seedDelivery(
                "eventRegistry:q5RelayKafkaOut" + suffix, loanId);
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        awaitBrokerReceived(loanId);
        assertThat(auditCount("SENT", seeded.eventId().toString()))
                .isEqualTo(1);
        Long inboxRows = jdbc.queryForObject("""
                select count(*) from event_inbox
                 where tenant_id = ? and event_id = ?
                """, Long.class, TENANT, seeded.eventId());
        assertThat(inboxRows).isEqualTo(1);

        // Phat lai trung (redelivery sau crash/replay): inbox hap thu,
        // khong gui broker lan hai.
        jdbc.update("""
                update event_delivery set status = 'PENDING',
                    next_attempt_at = now() where id = ?
                """, seeded.deliveryId());
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        assertThat(auditCount("SENT", seeded.eventId().toString()))
                .isEqualTo(1);
        System.out.println("Q5-RELAY-KAFKA-EVIDENCE eventId="
                + seeded.eventId() + " deliveryId=" + seeded.deliveryId()
                + " loanId=" + loanId);
    }

    @Test
    void relayRabbitOutboxToBrokerInbox() throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String queue = "q5-relay-rabbit-" + suffix;
        assertThat(channelService.deploy(TENANT,
                channel("q5RelayRabbitIn" + suffix, "inbound", "rabbitmq",
                        queue, Map.of("concurrency", "1")))
                .engineStatus()).isEqualTo("DEPLOYED");
        assertThat(channelService.deploy(TENANT,
                channel("q5RelayRabbitOut" + suffix, "outbound",
                        "rabbitmq", "q5.relay",
                        Map.of("exchange", "q5-relay-exchange-" + suffix,
                                "exchangeType", "direct",
                                "declareQueue", queue,
                                "routingKey", "q5.relay")))
                .engineStatus()).isEqualTo("DEPLOYED");

        String loanId = "L-Q5RR-" + UUID.randomUUID();
        Seeded seeded = seedDelivery(
                "eventRegistry:q5RelayRabbitOut" + suffix, loanId);
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        awaitBrokerReceived(loanId);
        assertThat(auditCount("SENT", seeded.eventId().toString()))
                .isEqualTo(1);
        System.out.println("Q5-RELAY-RABBIT-EVIDENCE eventId="
                + seeded.eventId() + " deliveryId=" + seeded.deliveryId()
                + " loanId=" + loanId);
    }

    @Test
    void dedupUniqueConstraintAtDbLevel() {
        String dedupKey = "q5-unique-" + UUID.randomUUID();
        String channelKey = "q5UniqueChannel";
        jdbc.update("""
                insert into event_instance_audit (created_at, tenant_id,
                    event_key, channel_key, direction, status, dedup_key,
                    source)
                values (now(), ?, ?, ?, 'outbound', 'SENT', ?, 'q5-test')
                """, TENANT, EVENT, channelKey, dedupKey);
        // Cung khoa SENT thu hai (race da instance) bi DB chan.
        assertThatThrownBy(() -> jdbc.update("""
                insert into event_instance_audit (created_at, tenant_id,
                    event_key, channel_key, direction, status, dedup_key,
                    source)
                values (now(), ?, ?, ?, 'outbound', 'SENT', ?, 'q5-test')
                """, TENANT, EVENT, channelKey, dedupKey))
                .isInstanceOf(DataIntegrityViolationException.class);
        // FAILED cung khoa van ghi duoc (retry khong bi chan).
        jdbc.update("""
                insert into event_instance_audit (created_at, tenant_id,
                    event_key, channel_key, direction, status, dedup_key,
                    source)
                values (now(), ?, ?, ?, 'outbound', 'FAILED', ?, 'q5-test')
                """, TENANT, EVENT, channelKey, dedupKey);
        // Tenant khac cung khoa khong dung nhau.
        jdbc.update("""
                insert into event_instance_audit (created_at, tenant_id,
                    event_key, channel_key, direction, status, dedup_key,
                    source)
                values (now(), 'QA-Q5-OTHER', ?, ?, 'outbound', 'SENT',
                    ?, 'q5-test')
                """, EVENT, channelKey, dedupKey);
        System.out.println("Q5-DEDUP-UNIQUE-EVIDENCE dedupKey=" + dedupKey);
    }

    @Test
    void dlqListReplayOnceAndSkipWithAudit() throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String outKey = "q5DlqKafkaOut" + suffix;
        // Poison: channel chua deploy -> relay FAILED (DLQ).
        String loanId = "L-Q5DLQ-" + UUID.randomUUID();
        Seeded seeded = seedDelivery("eventRegistry:" + outKey, loanId);
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId()))
                .isEqualTo("FAILED");

        // DLQ list qua HTTP, dung tenant + quyen.
        mockMvc.perform(get("/api/event-registry/ops/deliveries")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + seeded.deliveryId()
                        + "')].status").value("FAILED"));
        // Thieu quyen -> 403; tenant khac -> khong thay (404 khi replay).
        mockMvc.perform(get("/api/event-registry/ops/deliveries")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/event-registry/ops/deliveries/"
                        + seeded.deliveryId() + "/replay")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", "QA-Q5-OTHER")
                        .header("X-Groups", "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"cross tenant\"}"))
                .andExpect(status().isNotFound());

        // Deploy channel that roi replay qua HTTP: thanh cong dung 1 lan.
        String topic = "q5-dlq-kafka-" + suffix;
        channelService.deploy(TENANT,
                channel("q5DlqKafkaIn" + suffix, "inbound", "kafka",
                        topic, Map.of("concurrency", "1",
                                "groupId", "q5-dlq-" + suffix)));
        channelService.deploy(TENANT,
                channel(outKey, "outbound", "kafka", topic,
                        Map.of("recordKeyField", "loanId")));
        mockMvc.perform(post("/api/event-registry/ops/deliveries/"
                        + seeded.deliveryId() + "/replay")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"channel deployed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        awaitBrokerReceived(loanId);
        assertThat(auditCount("SENT", seeded.eventId().toString()))
                .isEqualTo(1);

        // Skip poison khac co audit unified.
        Seeded poison = seedDelivery(
                "eventRegistry:q5Missing" + suffix,
                "L-Q5SKIP-" + UUID.randomUUID());
        relay.runOnce();
        assertThat(deliveryStatus(poison.deliveryId()))
                .isEqualTo("FAILED");
        mockMvc.perform(post("/api/event-registry/ops/deliveries/"
                        + poison.deliveryId() + "/skip")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"poison q5\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SKIPPED"));
        assertThat(deliveryStatus(poison.deliveryId()))
                .isEqualTo("SKIPPED");
        Long skipAudit = jdbc.queryForObject("""
                select count(*) from unified_audit
                 where tenant_id = ? and action = 'event.delivery.skip'
                   and resource_id = ? and actor = 'q5-ops'
                """, Long.class, TENANT, poison.deliveryId().toString());
        assertThat(skipAudit).isEqualTo(1);
        Long replayAudit = jdbc.queryForObject("""
                select count(*) from unified_audit
                 where tenant_id = ? and action = 'event.delivery.replay'
                   and resource_id = ? and actor = 'q5-ops'
                """, Long.class, TENANT, seeded.deliveryId().toString());
        assertThat(replayAudit).isEqualTo(1);
        System.out.println("Q5-DLQ-EVIDENCE deliveryId="
                + seeded.deliveryId() + " skippedId="
                + poison.deliveryId());
    }

    @Test
    void pauseStopsTenantResumeSendsStatusHealthMetrics()
            throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String topic = "q5-pause-kafka-" + suffix;
        channelService.deploy(TENANT,
                channel("q5PauseKafkaIn" + suffix, "inbound", "kafka",
                        topic, Map.of("concurrency", "1",
                                "groupId", "q5-pause-" + suffix)));
        channelService.deploy(TENANT,
                channel("q5PauseKafkaOut" + suffix, "outbound", "kafka",
                        topic, Map.of("recordKeyField", "loanId")));
        String loanId = "L-Q5PAUSE-" + UUID.randomUUID();
        Seeded seeded = seedDelivery(
                "eventRegistry:q5PauseKafkaOut" + suffix, loanId);

        // Pause tenant: relay khong claim, message nam PENDING.
        mockMvc.perform(post("/api/event-registry/ops/relay/pause")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"maintenance q5\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paused").value(true))
                .andExpect(jsonPath("$.enabled").value(true));
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId()))
                .isEqualTo("PENDING");

        // Status so that + 403 khi thieu quyen.
        mockMvc.perform(get("/api/event-registry/ops/relay/status")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paused").value(true))
                .andExpect(jsonPath("$.pending").isNumber())
                .andExpect(jsonPath("$.failed").isNumber())
                .andExpect(jsonPath("$.delivered").isNumber());
        mockMvc.perform(get("/api/event-registry/ops/relay/status")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isForbidden());

        // Health indicator UP + metrics gauge co so that.
        var health = (org.springframework.boot.health.contributor
                .HealthIndicator) context.getBean(
                        "eventRelayHealthIndicator");
        assertThat(health.health().getStatus().getCode())
                .isEqualTo("UP");
        assertThat(health.health().getDetails())
                .containsEntry("enabled", true);
        var meters = context.getBean(
                io.micrometer.core.instrument.MeterRegistry.class);
        assertThat(meters.find("event_relay_deliveries")
                .tag("status", "PENDING").gauge()).isNotNull();
        assertThat(meters.find("event_relay_paused_tenants").gauge()
                .value()).isGreaterThanOrEqualTo(1.0);

        // Resume: gui tiep qua broker.
        mockMvc.perform(post("/api/event-registry/ops/relay/resume")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"done q5\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paused").value(false));
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        awaitBrokerReceived(loanId);
        Long pauseAudit = jdbc.queryForObject("""
                select count(*) from unified_audit
                 where tenant_id = ? and actor = 'q5-ops'
                   and action in ('event.relay.pause',
                                  'event.relay.resume')
                """, Long.class, TENANT);
        assertThat(pauseAudit).isGreaterThanOrEqualTo(2);
        System.out.println("Q5-PAUSE-EVIDENCE deliveryId="
                + seeded.deliveryId() + " loanId=" + loanId);
    }
}
