package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.example.spike.audit.api.AuditMirror;
import com.example.spike.dataobject.application.DataObjectAuditWriter;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogEntity;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogRepository;
import com.example.spike.eventregistry.application.EventAuditWriter;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditEntity;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditRepository;
import com.example.spike.hub.application.AuditSiloBackfillService;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;
import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import com.example.spike.sla.application.SlaAuditWriter;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Silo audit dual-write (batch C): event registry / SLA / data object
 * audit rows are mirrored into unified audit (+ Quickwit outbox) with
 * a normalised correlation token, and the Hub backfill mirrors
 * historical silo rows idempotently.
 */
@SpringBootTest
class AuditSiloMirrorTest {

    @Autowired EventAuditWriter eventWriter;
    @Autowired SlaAuditWriter slaWriter;
    @Autowired DataObjectAuditWriter dataObjectWriter;
    @Autowired EventAuditRepository eventRepository;
    @Autowired SlaAuditRepository slaRepository;
    @Autowired AuditLogRepository dataObjectRepository;
    @Autowired SlaInstanceRepository slaInstanceRepository;
    @Autowired UnifiedAuditRepository unifiedRepository;
    @Autowired AuditOutboxRepository outboxRepository;
    @Autowired AuditSiloBackfillService backfillService;
    @Autowired WebApplicationContext context;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void liveDualWriteMirrorsEventSlaAndDataObject() {
        String tenant = tenant("live");

        // Event: explicit correlationId wins, payload never mirrored.
        EventAuditEntity event = eventWriter.record(new EventAuditEntity(
                tenant, "loanApproved", "loanChannel", ChannelTypes.INBOUND,
                EventAuditEntity.STATUS_RECEIVED,
                "{\"loanId\":\"L-9\",\"correlationId\":\"corr-abc\"}",
                "{\"secretPayload\":\"do-not-mirror\"}", "dedup-1",
                "webhook", null));
        UnifiedAuditEntity eventRow = mirrored(tenant,
                AuditMirror.SOURCE_EVENT, event.getId());
        assertThat(eventRow.getCategory()).isEqualTo(AuditDefaults.SYNC);
        assertThat(eventRow.getAction()).isEqualTo("event.inbound.received");
        assertThat(eventRow.getActorType())
                .isEqualTo(AuditDefaults.ACTOR_ASYNC);
        assertThat(eventRow.getResourceType()).isEqualTo("event");
        assertThat(eventRow.getResourceId()).isEqualTo("loanApproved");
        assertThat(eventRow.getOutcome()).isEqualTo(AuditDefaults.SUCCESS);
        assertThat(eventRow.getCorrelationId()).isEqualTo("corr-abc");
        assertThat(eventRow.getDetail())
                .contains("correlation=corr-abc;")
                .contains("channel=loanChannel")
                .doesNotContain("do-not-mirror");
        assertThat(outboxRepository.findByAuditId(eventRow.getId()))
                .isPresent();

        // Event without correlationId: sorted correlation pairs, DENIED.
        EventAuditEntity rejected = eventWriter.record(new EventAuditEntity(
                tenant, "loanApproved", "loanChannel", ChannelTypes.INBOUND,
                EventAuditEntity.STATUS_REJECTED, "{\"loanId\":\"L-10\"}",
                "raw", null, "webhook", "bad signature token=abc123"));
        UnifiedAuditEntity rejectedRow = mirrored(tenant,
                AuditMirror.SOURCE_EVENT, rejected.getId());
        assertThat(rejectedRow.getOutcome()).isEqualTo(AuditDefaults.DENIED);
        assertThat(rejectedRow.getDetail())
                .contains("correlation=loanId:L-10;")
                .doesNotContain("abc123");

        // SLA: correlation from the instance case scope, email redacted,
        // breach maps to FAILURE.
        SlaInstanceEntity instance = slaInstance(tenant, "case-123");
        SlaAuditEntity sla = slaWriter.record(new SlaAuditEntity(tenant,
                instance.getId(), AuditEventTypes.COMPLETION_BREACHED, null,
                "notified lead@example.com about breach"));
        UnifiedAuditEntity slaRow = mirrored(tenant, AuditMirror.SOURCE_SLA,
                sla.getId());
        assertThat(slaRow.getCategory()).isEqualTo(AuditDefaults.CONFIG);
        assertThat(slaRow.getAction()).isEqualTo("sla.completion_breached");
        assertThat(slaRow.getActorType())
                .isEqualTo(AuditDefaults.ACTOR_SYSTEM);
        assertThat(slaRow.getResourceType()).isEqualTo("slaInstance");
        assertThat(slaRow.getResourceId())
                .isEqualTo(String.valueOf(instance.getId()));
        assertThat(slaRow.getOutcome()).isEqualTo(AuditDefaults.FAILURE);
        assertThat(slaRow.getCorrelationId()).isEqualTo("case:case-123");
        assertThat(slaRow.getDetail())
                .contains("correlation=case:case-123;")
                .doesNotContain("lead@example.com");
        assertThat(outboxRepository.findByAuditId(slaRow.getId()))
                .isPresent();

        // Data object: actor + instance correlation.
        AuditLogEntity dataObject = dataObjectWriter.record(
                new AuditLogEntity(tenant, "customer", 77L, "update",
                        "alice", "updated EXT-1"));
        UnifiedAuditEntity dataRow = mirrored(tenant,
                AuditMirror.SOURCE_DATA_OBJECT, dataObject.getId());
        assertThat(dataRow.getCategory()).isEqualTo(AuditDefaults.CONTENT);
        assertThat(dataRow.getAction()).isEqualTo("dataobject.update");
        assertThat(dataRow.getActor()).isEqualTo("alice");
        assertThat(dataRow.getResourceId()).isEqualTo("customer:77");
        assertThat(dataRow.getCorrelationId())
                .isEqualTo("dataObject:customer:77");
        assertThat(dataRow.getDetail())
                .contains("correlation=dataObject:customer:77;");
        assertThat(outboxRepository.findByAuditId(dataRow.getId()))
                .isPresent();
    }

    @Test
    void backfillMirrorsHistoricalRowsIdempotently() {
        String tenant = tenant("backfill");
        // Historical silo rows: written directly, no mirror yet.
        EventAuditEntity event = eventRepository.save(new EventAuditEntity(
                tenant, "oldEvent", "oldChannel", ChannelTypes.OUTBOUND,
                EventAuditEntity.STATUS_SENT, "{\"loanId\":\"L-1\"}",
                "{}", null, "internal", null));
        SlaAuditEntity sla = slaRepository.save(new SlaAuditEntity(tenant,
                null, AuditEventTypes.DEFINITION_DEPLOYED, "bob",
                "loanApplicationSLA v3"));
        AuditLogEntity dataObject = dataObjectRepository.save(
                new AuditLogEntity(tenant, "customer", 5L, "create",
                        "bob", "created EXT-5"));
        // One row already mirrored live: backfill must skip it.
        EventAuditEntity live = eventWriter.record(new EventAuditEntity(
                tenant, "liveEvent", "oldChannel", ChannelTypes.INBOUND,
                EventAuditEntity.STATUS_RECEIVED, "{}", "{}", null,
                "internal", null));

        var first = backfillService.backfill(tenant, 100);
        assertThat(first.created()).isEqualTo(3);
        assertThat(first.sources()).allMatch(s -> s.exhausted());
        for (var entry : List.of(
                new Object[]{AuditMirror.SOURCE_EVENT, event.getId()},
                new Object[]{AuditMirror.SOURCE_SLA, sla.getId()},
                new Object[]{AuditMirror.SOURCE_DATA_OBJECT,
                        dataObject.getId()})) {
            UnifiedAuditEntity row = mirrored(tenant, (String) entry[0],
                    (Long) entry[1]);
            assertThat(row.getDetail()).contains("backfill=true;")
                    .contains("originalAt=");
            assertThat(outboxRepository.findByAuditId(row.getId()))
                    .isPresent();
        }
        assertThat(mirrored(tenant, AuditMirror.SOURCE_EVENT, event.getId())
                .getDetail()).contains("correlation=loanId:L-1;");

        long unifiedBefore = unifiedCount(tenant);
        var second = backfillService.backfill(tenant, 100);
        assertThat(second.created()).isZero();
        assertThat(unifiedCount(tenant)).isEqualTo(unifiedBefore);
        // Live row still has exactly one mirror.
        assertThat(mirrorCount(tenant, AuditMirror.SOURCE_EVENT,
                live.getId())).isEqualTo(1);
    }

    @Test
    void backfillEndpointRequiresHubPermission() throws Exception {
        String tenant = tenant("endpoint");
        eventRepository.save(new EventAuditEntity(tenant, "oldEvent",
                "oldChannel", ChannelTypes.INBOUND,
                EventAuditEntity.STATUS_RECEIVED, "{}", "{}", null,
                "internal", null));

        mockMvc.perform(post("/api/hub/audit-backfill")
                        .header("X-User", "outsider")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/hub/audit-backfill")
                        .header("X-User", "operator")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-hub"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(tenant))
                .andExpect(jsonPath("$.sources.length()").value(3))
                .andExpect(jsonPath("$.sources[0].created").value(1));

        // Second run through the endpoint creates nothing new.
        mockMvc.perform(post("/api/hub/audit-backfill")
                        .header("X-User", "operator")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "access-hub"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sources[0].created").value(0));
    }

    private SlaInstanceEntity slaInstance(String tenant, String caseId) {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId(tenant);
        instance.setDefinitionKey("loanApplicationSLA");
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot("{}");
        instance.setScopeType("CASE");
        instance.setScopeId(caseId);
        instance.setCaseInstanceId(caseId);
        instance.setState("RUNNING");
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(Instant.now());
        return slaInstanceRepository.save(instance);
    }

    private UnifiedAuditEntity mirrored(String tenant, String source,
                                        Long siloId) {
        List<UnifiedAuditEntity> rows = unifiedRepository.findAll(
                markerSpec(tenant, source, siloId));
        assertThat(rows).as("mirror of %s#%s", source, siloId).hasSize(1);
        return rows.get(0);
    }

    private long mirrorCount(String tenant, String source, Long siloId) {
        return unifiedRepository.count(markerSpec(tenant, source, siloId));
    }

    private long unifiedCount(String tenant) {
        Specification<UnifiedAuditEntity> spec = (root, query, cb) ->
                cb.equal(root.get("tenantId"), tenant);
        return unifiedRepository.count(spec);
    }

    private Specification<UnifiedAuditEntity> markerSpec(String tenant,
                                                         String source,
                                                         Long siloId) {
        String marker = AuditMirror.sourceMarker(source, siloId);
        return (root, query, cb) -> cb.and(
                cb.equal(root.get("tenantId"), tenant),
                cb.like(root.get("detail"), "%" + marker + "%"));
    }

    private static String tenant(String label) {
        return "mirror-" + label + "-" + System.nanoTime();
    }
}
