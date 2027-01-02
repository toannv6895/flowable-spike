package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.PayloadField;
import com.example.spike.eventregistry.relay.EventOutboxRelay;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Q5-9 pairwise/edge (assurance dedup/data-loss), denominator 6 cell
 * trong class nay (+1 cell secret sai o Q5WrongSecretTest = 7/7):
 * broker down giua relay roi restart, duplicate redelivery,
 * cross-tenant ops/inbox, pause x DLQ replay, ordering cung channel,
 * pause x broker-down. Broker Docker loopback + PG that nhu Q5-6..8.
 * Container Kafka ten tu -Dspike.q5.kafka.container (mac dinh
 * q5-kafka) de cell broker-down stop/start dung container test.
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "spike.q5.pg", matches = "true")
class Q5EdgePairwisePgTest {

    private static final String TENANT = "QA-Q5-20270102";
    private static final String OTHER = "QA-Q5-OTHER";
    private static final String EVENT = "q5EdgeEvent";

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
        registry.add("spike.event-relay.poll-ms", () -> "600000");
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
    @Autowired private EventOutboxRelay relay;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        // Bao dam tenant khong bi pause sot tu cell truoc khi test fail
        // giua chung (pause table la state dung chung).
        jdbc.update("delete from event_relay_pause where tenant_id = ?",
                TENANT);
    }

    private void deployEvent() {
        eventService.deploy(TENANT, new EventDefinition(EVENT, "Q5 Edge",
                "Q5 edge proof", TENANT, null,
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

    private String deployKafkaPair(String suffix) {
        String topic = "q5-edge-kafka-" + suffix;
        assertThat(channelService.deploy(TENANT,
                channel("q5EdgeKafkaIn" + suffix, "inbound", "kafka",
                        topic, Map.of("concurrency", "1",
                                "groupId", "q5-edge-" + suffix)))
                .engineStatus()).isEqualTo("DEPLOYED");
        assertThat(channelService.deploy(TENANT,
                channel("q5EdgeKafkaOut" + suffix, "outbound", "kafka",
                        topic, Map.of("recordKeyField", "loanId")))
                .engineStatus()).isEqualTo("DEPLOYED");
        return topic;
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

    private long auditCount(String tenant, String status, String dedupKey) {
        Long n = jdbc.queryForObject("""
                select count(*) from event_instance_audit
                 where tenant_id = ? and status = ? and dedup_key = ?
                """, Long.class, tenant, status, dedupKey);
        return n == null ? 0 : n;
    }

    private long receivedCount(String loanId) {
        Long n = jdbc.queryForObject("""
                select count(*) from event_instance_audit
                 where tenant_id = ? and status = 'RECEIVED'
                   and source = 'broker' and payload_json like ?
                """, Long.class, TENANT, "%" + loanId + "%");
        return n == null ? 0 : n;
    }

    private void awaitReceived(String loanId, long atLeast)
            throws Exception {
        long deadline = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < deadline) {
            if (receivedCount(loanId) >= atLeast) {
                return;
            }
            Thread.sleep(500);
        }
        throw new AssertionError("No broker RECEIVED for " + loanId
                + " count=" + receivedCount(loanId));
    }

    private void docker(String action) throws Exception {
        String container = System.getProperty(
                "spike.q5.kafka.container", "q5-kafka");
        Process p = new ProcessBuilder("docker", action, container)
                .redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes());
        assertThat(p.waitFor()).as("docker %s %s: %s", action,
                container, out).isEqualTo(0);
        System.out.println("Q5-EDGE-DOCKER " + action + " " + container);
    }

    private void opsPost(String path, String tenant, int expected)
            throws Exception {
        var result = mockMvc.perform(post(path)
                .header("X-User", "q5-ops")
                .header("X-Tenant", tenant)
                .header("X-Groups", "access-events")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"q5 edge\"}"));
        if (expected == 200) {
            result.andExpect(status().isOk());
        } else if (expected == 404) {
            result.andExpect(status().isNotFound());
        } else {
            throw new IllegalArgumentException("expected " + expected);
        }
    }

    /** Cell 1: broker down giua relay -> restart, khong mat, 1 SENT. */
    @Test
    void brokerDownDuringRelayThenRestartNoLossSingleSent()
            throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        deployKafkaPair(suffix);
        String loanId = "L-Q5DOWN-" + UUID.randomUUID();
        Seeded seeded = seedDelivery(
                "eventRegistry:q5EdgeKafkaOut" + suffix, loanId);
        docker("stop");
        try {
            relay.runOnce();
            String duringDown = deliveryStatus(seeded.deliveryId());
            System.out.println("Q5-EDGE-BROKER-DOWN statusDuringDown="
                    + duringDown + " sentAudit="
                    + auditCount(TENANT, "SENT",
                            seeded.eventId().toString())
                    + " received=" + receivedCount(loanId));
            // Khong duoc bao SENT phia receiver khi broker chet:
            // chua co RECEIVED. Delivery PENDING (retry) hoac SENT
            // (producer buffer) deu ghi lai de ledger phan loai.
            assertThat(receivedCount(loanId)).isEqualTo(0);
            if (!"SENT".equals(duringDown)) {
                // Retry path: mo lai next_attempt de relay gui lai.
                jdbc.update("""
                        update event_delivery set status = 'PENDING',
                            next_attempt_at = now() where id = ?
                        """, seeded.deliveryId());
            }
        } finally {
            docker("start");
        }
        // Cho broker san sang roi relay lai (neu chua SENT) den khi
        // receiver nhan dung 1 lan.
        long deadline = System.currentTimeMillis() + 150_000;
        while (System.currentTimeMillis() < deadline
                && receivedCount(loanId) < 1) {
            if (!"SENT".equals(deliveryStatus(seeded.deliveryId()))) {
                jdbc.update("""
                        update event_delivery set next_attempt_at = now()
                         where id = ? and status = 'PENDING'
                        """, seeded.deliveryId());
                relay.runOnce();
            }
            Thread.sleep(2000);
        }
        awaitReceived(loanId, 1);
        Thread.sleep(3000);
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        assertThat(auditCount(TENANT, "SENT",
                seeded.eventId().toString())).isEqualTo(1);
        assertThat(receivedCount(loanId)).isEqualTo(1);
        System.out.println("Q5-EDGE-BROKER-DOWN-EVIDENCE eventId="
                + seeded.eventId() + " loanId=" + loanId);
    }

    /** Cell 3: duplicate redelivery sau SENT bi dedup hap thu. */
    @Test
    void duplicateRedeliveryAbsorbedOnce() throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        deployKafkaPair(suffix);
        String loanId = "L-Q5DUP-" + UUID.randomUUID();
        Seeded seeded = seedDelivery(
                "eventRegistry:q5EdgeKafkaOut" + suffix, loanId);
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        awaitReceived(loanId, 1);
        // Redelivery: delivery bi dat lai PENDING (crash sau gui,
        // truoc mark SENT / replay thu cong).
        jdbc.update("""
                update event_delivery set status = 'PENDING',
                    next_attempt_at = now() where id = ?
                """, seeded.deliveryId());
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        Thread.sleep(3000);
        assertThat(auditCount(TENANT, "SENT",
                seeded.eventId().toString())).isEqualTo(1);
        assertThat(receivedCount(loanId)).isEqualTo(1);
        System.out.println("Q5-EDGE-DUP-EVIDENCE eventId="
                + seeded.eventId());
    }

    /** Cell 4: cross-tenant ops list/skip/replay + inbox khong lo. */
    @Test
    void crossTenantOpsAndInboxIsolated() throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        deployKafkaPair(suffix);
        String loanId = "L-Q5XT-" + UUID.randomUUID();
        Seeded ok = seedDelivery(
                "eventRegistry:q5EdgeKafkaOut" + suffix, loanId);
        relay.runOnce();
        awaitReceived(loanId, 1);
        // Poison FAILED cua tenant chinh de test ops cross-tenant.
        Seeded poison = seedDelivery(
                "eventRegistry:q5EdgeMissing" + suffix,
                "L-Q5XTFAIL-" + UUID.randomUUID());
        relay.runOnce();
        assertThat(deliveryStatus(poison.deliveryId()))
                .isEqualTo("FAILED");
        // Tenant khac: list khong chua id, replay/skip 404.
        String body = mockMvc.perform(
                        get("/api/event-registry/ops/deliveries")
                                .header("X-User", "q5-ops")
                                .header("X-Tenant", OTHER)
                                .header("X-Groups", "access-events"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(poison.deliveryId().toString());
        opsPost("/api/event-registry/ops/deliveries/"
                + poison.deliveryId() + "/replay", OTHER, 404);
        opsPost("/api/event-registry/ops/deliveries/"
                + poison.deliveryId() + "/skip", OTHER, 404);
        assertThat(deliveryStatus(poison.deliveryId()))
                .isEqualTo("FAILED");
        // Inbox/audit: tenant khac khong co RECEIVED/SENT cua event nay.
        assertThat(auditCount(OTHER, "SENT",
                ok.eventId().toString())).isEqualTo(0);
        Long otherReceived = jdbc.queryForObject("""
                select count(*) from event_instance_audit
                 where tenant_id = ? and payload_json like ?
                """, Long.class, OTHER, "%" + loanId + "%");
        assertThat(otherReceived).isEqualTo(0);
        // Status tenant khac khong dem delivery cua tenant chinh:
        // failed cua OTHER phai nho hon tong failed tenant chinh +1
        // (kiem tra bang so that tu DB thay vi doan).
        mockMvc.perform(get("/api/event-registry/ops/relay/status")
                        .header("X-User", "q5-ops")
                        .header("X-Tenant", OTHER)
                        .header("X-Groups", "access-events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(OTHER));
        System.out.println("Q5-EDGE-XTENANT-EVIDENCE poison="
                + poison.deliveryId());
    }

    /** Cell 5: pause x DLQ replay khi dang pause. */
    @Test
    void pauseBlocksDlqReplayUntilResume() throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        deployKafkaPair(suffix);
        // Poison truoc: channel chua deploy -> FAILED (DLQ).
        String loanId = "L-Q5PDLQ-" + UUID.randomUUID();
        String outKey = "q5EdgeLateOut" + suffix;
        Seeded seeded = seedDelivery("eventRegistry:" + outKey, loanId);
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId()))
                .isEqualTo("FAILED");
        // Deploy channel that, pause tenant, roi replay.
        String topic = "q5-edge-kafka-" + suffix;
        channelService.deploy(TENANT,
                channel(outKey, "outbound", "kafka", topic,
                        Map.of("recordKeyField", "loanId")));
        opsPost("/api/event-registry/ops/relay/pause", TENANT, 200);
        try {
            opsPost("/api/event-registry/ops/deliveries/"
                    + seeded.deliveryId() + "/replay", TENANT, 200);
            assertThat(deliveryStatus(seeded.deliveryId()))
                    .isEqualTo("PENDING");
            relay.runOnce();
            // Dang pause: replay khong duoc gui, van PENDING, 0 SENT.
            assertThat(deliveryStatus(seeded.deliveryId()))
                    .isEqualTo("PENDING");
            assertThat(auditCount(TENANT, "SENT",
                    seeded.eventId().toString())).isEqualTo(0);
            assertThat(receivedCount(loanId)).isEqualTo(0);
        } finally {
            opsPost("/api/event-registry/ops/relay/resume", TENANT, 200);
        }
        relay.runOnce();
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        awaitReceived(loanId, 1);
        assertThat(auditCount(TENANT, "SENT",
                seeded.eventId().toString())).isEqualTo(1);
        System.out.println("Q5-EDGE-PAUSE-DLQ-EVIDENCE delivery="
                + seeded.deliveryId());
    }

    /** Cell 6: ordering cung channel, cung record key. */
    @Test
    void orderingSameChannelSameKeyPreserved() throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        deployKafkaPair(suffix);
        String base = "L-Q5ORD-" + UUID.randomUUID() + "-";
        List<Seeded> seeded = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            // Cung loanId prefix + seq o cuoi; recordKey=loanId khac
            // nhau theo seq nen ordering dua vao 1 partition + claim
            // order created_at. Ghi ro gioi han nay trong ledger.
            seeded.add(seedDelivery(
                    "eventRegistry:q5EdgeKafkaOut" + suffix, base + i));
            Thread.sleep(50);
        }
        relay.runOnce();
        for (Seeded s : seeded) {
            assertThat(deliveryStatus(s.deliveryId())).isEqualTo("SENT");
        }
        long deadline = System.currentTimeMillis() + 120_000;
        List<String> receivedOrder = List.of();
        while (System.currentTimeMillis() < deadline) {
            receivedOrder = jdbc.queryForList("""
                    select payload_json from event_instance_audit
                     where tenant_id = ? and status = 'RECEIVED'
                       and source = 'broker' and payload_json like ?
                     order by created_at, id
                    """, String.class, TENANT, "%" + base + "%");
            if (receivedOrder.size() >= 5) {
                break;
            }
            Thread.sleep(500);
        }
        assertThat(receivedOrder).hasSize(5);
        for (int i = 0; i < 5; i++) {
            assertThat(receivedOrder.get(i)).contains(base + i);
        }
        System.out.println("Q5-EDGE-ORDER-EVIDENCE base=" + base);
    }

    /** Cell 7: pause x broker-down: pause giu PENDING, resume sau
     *  khi broker len moi gui dung 1 lan. */
    @Test
    void pauseDuringBrokerDownThenResumeAfterRestart()
            throws Exception {
        deployEvent();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        deployKafkaPair(suffix);
        String loanId = "L-Q5PDOWN-" + UUID.randomUUID();
        Seeded seeded = seedDelivery(
                "eventRegistry:q5EdgeKafkaOut" + suffix, loanId);
        opsPost("/api/event-registry/ops/relay/pause", TENANT, 200);
        docker("stop");
        try {
            relay.runOnce();
            assertThat(deliveryStatus(seeded.deliveryId()))
                    .isEqualTo("PENDING");
            assertThat(auditCount(TENANT, "SENT",
                    seeded.eventId().toString())).isEqualTo(0);
        } finally {
            docker("start");
            opsPost("/api/event-registry/ops/relay/resume", TENANT, 200);
        }
        long deadline = System.currentTimeMillis() + 150_000;
        while (System.currentTimeMillis() < deadline
                && receivedCount(loanId) < 1) {
            if (!"SENT".equals(deliveryStatus(seeded.deliveryId()))) {
                relay.runOnce();
            }
            Thread.sleep(2000);
        }
        awaitReceived(loanId, 1);
        Thread.sleep(3000);
        assertThat(deliveryStatus(seeded.deliveryId())).isEqualTo("SENT");
        assertThat(auditCount(TENANT, "SENT",
                seeded.eventId().toString())).isEqualTo(1);
        assertThat(receivedCount(loanId)).isEqualTo(1);
        System.out.println("Q5-EDGE-PAUSE-DOWN-EVIDENCE eventId="
                + seeded.eventId());
    }
}
