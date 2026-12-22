package com.example.spike.sla.phase1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.example.spike.platform.api.TenantHeaderFilter;
import com.example.spike.platform.audit.quickwit.AuditSearchService;
import com.example.spike.sla.application.SlaDashboardService;
import com.example.spike.sla.application.SlaDefinitionValidator;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.phase1.application.SlaOverviewService;
import com.example.spike.sla.phase1.domain.RepeatingEscalationTemplate;
import com.example.spike.sla.phase1.domain.UrgencyScorer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * SLA phase 1 regression: repeating-escalation template expansion,
 * cumulative urgency ordering, overview contract, permission and
 * tenant isolation. Core runtime behaviour is covered elsewhere.
 */
@SpringBootTest
class SlaPhase1Test {

    private static final String TENANT = "phase1-tenant";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private SlaOverviewService overviewService;
    @Autowired
    private SlaInstanceRepository instanceRepository;
    @Autowired
    private SlaDashboardService dashboardService;

    private MockMvc mockMvc;
    private Instant now;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        now = Instant.now();
        if (!instanceRepository.findByTenantIdOrderByIdDesc(TENANT)
                .isEmpty()) {
            return;
        }
        // Overdue case (highest urgency), at-risk task, suspended,
        // completed (excluded from inbox), other-tenant noise.
        SlaInstanceEntity overdue = instance(TENANT, "loanApplicationSLA",
                ScopeTypes.CASE, InstanceStates.ACTIVE,
                now.minus(2, ChronoUnit.HOURS),
                now.minus(1, ChronoUnit.HOURS), true, true);
        overdue.setFiredEscalationStepIds("passed-deadline-r1,"
                + "passed-deadline-r2");
        instanceRepository.save(overdue);
        instanceRepository.save(instance(TENANT, "loanApplicationSLA",
                ScopeTypes.TASK, InstanceStates.ACTIVE, null,
                now.plus(30, ChronoUnit.MINUTES), false, false));
        instanceRepository.save(instance(TENANT, "caseSla",
                ScopeTypes.CASE, InstanceStates.SUSPENDED, null,
                now.minus(1, ChronoUnit.HOURS), false, true));
        SlaInstanceEntity completed = instance(TENANT, "caseSla",
                ScopeTypes.CASE, InstanceStates.COMPLETED, null,
                now.minus(3, ChronoUnit.HOURS), false, false);
        completed.setReactionActual(now.minus(4, ChronoUnit.HOURS));
        completed.setCompletionActual(now.minus(3, ChronoUnit.HOURS));
        instanceRepository.save(completed);
        instanceRepository.save(instance(TENANT + "-other",
                "loanApplicationSLA", ScopeTypes.CASE,
                InstanceStates.ACTIVE, null,
                now.minus(1, ChronoUnit.HOURS), true, true));
    }

    @Test
    void sampleTemplateExpandsToRepeatingPostDeadlineSteps() {
        List<SlaDefinition.EscalationStep> steps =
                RepeatingEscalationTemplate.sample().expand();
        assertEquals(5, steps.size());
        assertEquals("passed-deadline-r1", steps.get(0).stepId());
        assertEquals("after", steps.get(0).escalationRelativeType());
        assertEquals("completion", steps.get(0).escalationType());
        assertEquals("4", steps.get(0).escalationTimeValue());
        assertEquals("20", steps.get(4).escalationTimeValue());
        assertEquals("email", steps.get(0).action());
        assertEquals("priority", steps.get(1).action());
        assertEquals(70, steps.get(1).actionConfig()
                .get("priorityPayload").get("value").asInt());
        assertEquals("assignment", steps.get(2).action());
        // Deployable default: reassign to the assignee's manager.
        var assignment = steps.get(2).actionConfig()
                .get("assignmentPayload").get(0);
        assertEquals("assignee", assignment.get("type").asString());
        assertEquals("orgRule", assignment.get("selection").asString());
        assertEquals("assigneeManager",
                assignment.get("rule").asString());
        assertTrue(RepeatingEscalationTemplate.missingFields(steps)
                .isEmpty());
        // Last ladder rung repeats; priority payload stays capped.
        assertEquals("assignment", steps.get(4).action());
    }

    @Test
    void templateValidationIsFailClosed() {
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("x", "completion", 0,
                        "hour", 5, 50, 10, null, null).expand());
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("x", "completion", 4,
                        "hour", 99, 50, 10, null, null).expand());
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("x", "completion", 4,
                        "hour", 5, 50, 10, List.of("bogus"), null).expand());
    }

    @Test
    void urgencyAccumulatesAndExplainsEveryPoint() {
        UrgencyScorer.Score score = UrgencyScorer.score(
                new UrgencyScorer.Snapshot(InstanceStates.ACTIVE,
                        now.minus(2, ChronoUnit.HOURS), null, true,
                        now.minus(1, ChronoUnit.HOURS), null, true, 2),
                now, Duration.ofHours(4));
        assertEquals(40 + 25 + 10, score.total());
        assertTrue(score.overdue());
        assertEquals(3, score.breakdown().size());
    }

    @Test
    void inboxOrdersByUrgencySuspendedLastCompletedExcluded() {
        var inbox = overviewService.urgencyInbox(TENANT, 4, 50, now);
        assertEquals(3, inbox.items().size());
        assertEquals(ScopeTypes.CASE, inbox.items().get(0).scopeType());
        assertTrue(inbox.items().get(0).urgency()
                > inbox.items().get(1).urgency());
        assertEquals(InstanceStates.SUSPENDED,
                inbox.items().get(2).state());
    }

    @Test
    void overviewEmbedsDashboardPercentilesAndAuditSource() {
        var overview = overviewService.overview(TENANT, 4, now);
        assertEquals(4, overview.dashboard().kpis().total());
        assertEquals(3, overview.urgencyInbox().size());
        assertEquals(1, overview.completionDuration().sampleCount());
        assertTrue(overview.auditSource() != null
                && !overview.auditSource().isBlank());
        assertTrue(overview.auditFreshness() != null
                && !overview.auditFreshness().isBlank());
        // Single-load dashboard must match the core dashboard service.
        assertEquals(dashboardService.dashboard(TENANT, 4, now),
                overview.dashboard());
    }

    @Test
    void endpointsRequirePermissionAndIsolateTenant() throws Exception {
        mockMvc.perform(post("/api/sla/escalation-templates/expand")
                        .header("X-User", "olivia")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.repeatCount").value(5))
                .andExpect(jsonPath("$.steps[0].stepId")
                        .value("passed-deadline-r1"))
                .andExpect(jsonPath("$.deployable").value(true))
                .andExpect(jsonPath("$.missingFields").isEmpty());

        mockMvc.perform(post("/api/sla/escalation-templates/expand")
                        .header("X-User", "mallory")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/sla/dashboard/overview")
                        .header("X-User", "olivia")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-slas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dashboard.kpis.total").value(4))
                .andExpect(jsonPath("$.urgencyInbox[0].scopeType")
                        .value("CASE"));

        mockMvc.perform(get("/api/sla/urgency/inbox")
                        .header("X-User", "olivia")
                        .header("X-Tenant", "phase1-empty-tenant")
                        .header("X-Groups", "access-slas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    /** M1/CLOSE 1: sample expansion passes the real core validator. */
    @Test
    void sampleExpansionIsDeployableUnderCoreValidator() {
        var steps = RepeatingEscalationTemplate.sample().expand();
        assertTrue(validateWithCore(steps).isEmpty(),
                () -> validateWithCore(steps).toString());
    }

    /** M1: non-defaultable actions report deployable=false + fields. */
    @Test
    void nonDefaultableLadderReportsMissingFields() {
        var template = new RepeatingEscalationTemplate("x", "completion",
                4, "hour", 2, 50, 10,
                List.of("startProcess", "variable"), null);
        var steps = template.expand();
        var missing = RepeatingEscalationTemplate.missingFields(steps);
        assertEquals(2, missing.size());
        assertEquals(List.of("startProcessPayload.key"),
                missing.get(0).fields());
        assertEquals(List.of("variablePayload.name",
                "variablePayload.valueExpression"),
                missing.get(1).fields());
        // Flag matches the core validator: not deployable as-is.
        assertFalse(validateWithCore(steps).isEmpty());
    }

    private List<?> validateWithCore(
            List<SlaDefinition.EscalationStep> steps) {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode content = mapper.createObjectNode();
        content.put("key", "phase1Deployable");
        content.put("name", "Phase 1 deployable");
        content.put("slaType", "completion");
        content.put("completionDueDateValue", "8");
        content.put("completionDueDateTimeUnit", "hour");
        content.set("escalationDefinitions",
                mapper.valueToTree(steps));
        return new SlaDefinitionValidator().validate(content);
    }

    /** M2/CLOSE 2: templateKey whitelist, interval caps, collisions. */
    @Test
    void templateKeyIntervalAndCollisionValidation() {
        for (String badKey : List.of("a,b", "a b", " a", "a/b",
                "x".repeat(65))) {
            assertThrows(SlaException.class, () ->
                    new RepeatingEscalationTemplate(badKey, "completion",
                            4, "hour", 5, 50, 10, null, null).expand(),
                    badKey);
        }
        // Interval caps per unit + total span cap.
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("x", "completion",
                        86_401, "second", 1, 50, 10, null, null)
                        .expand());
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("x", "completion",
                        721, "hour", 1, 50, 10, null, null).expand());
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("x", "completion",
                        91, "day", 1, 50, 10, null, null).expand());
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("x", "completion",
                        90, "day", 5, 50, 10, null, null).expand());
        // Empty ladder is an error, not the default ladder.
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("x", "completion",
                        4, "hour", 5, 50, 10, List.of(), null).expand());
        // Generated stepId colliding with an existing step: 422.
        assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("passed-deadline",
                        "completion", 4, "hour", 5, 50, 10, null,
                        List.of("passed-deadline-r3")).expand());
        // Non-colliding existing ids expand fine.
        assertEquals(5, new RepeatingEscalationTemplate(
                "passed-deadline", "completion", 4, "hour", 5, 50, 10,
                null, List.of("other-r1")).expand().size());
    }

    /** M4/CLOSE 4: audit failure degrades only the audit part. */
    @Test
    void overviewAuditFailureDegradesWithoutSinkingKpis() {
        SlaInstanceRepository instances =
                mock(SlaInstanceRepository.class);
        when(instances.findByTenantIdOrderByIdDesc(eq(TENANT), any()))
                .thenReturn(instanceRepository
                        .findByTenantIdOrderByIdDesc(TENANT));
        SlaAuditRepository audits = mock(SlaAuditRepository.class);
        when(audits.findByTenantIdAndEventTypeInOrderByIdDesc(
                eq(TENANT), any(), any())).thenReturn(List.of());
        when(audits
                .findByTenantIdAndSlaInstanceIdInAndEventTypeInOrderByIdAsc(
                        eq(TENANT), any(), any()))
                .thenReturn(List.of());
        AuditSearchService auditSearch = mock(AuditSearchService.class);
        when(auditSearch.search(eq(TENANT), any()))
                .thenThrow(new IllegalStateException("audit down"));
        var service = new SlaOverviewService(instances, audits,
                auditSearch);
        var overview = service.overview(TENANT, 4, now);
        assertEquals(4, overview.dashboard().kpis().total());
        assertEquals(3, overview.urgencyInbox().size());
        assertTrue(overview.auditDegraded());
        assertEquals("unavailable", overview.auditSource());
        assertEquals("unavailable", overview.auditFreshness());
        assertFalse(overview.auditHasMore());
        assertTrue(overview.recentAuditEvents().isEmpty());
    }

    /** M4: hasMore/freshness pass through from the audit search. */
    @Test
    void overviewAuditHasMoreAndFreshnessPassThrough() {
        SlaInstanceRepository instances =
                mock(SlaInstanceRepository.class);
        when(instances.findByTenantIdOrderByIdDesc(eq(TENANT), any()))
                .thenReturn(List.of());
        SlaAuditRepository audits = mock(SlaAuditRepository.class);
        when(audits.findByTenantIdAndEventTypeInOrderByIdDesc(
                eq(TENANT), any(), any())).thenReturn(List.of());
        when(audits
                .findByTenantIdAndSlaInstanceIdInAndEventTypeInOrderByIdAsc(
                        eq(TENANT), any(), any()))
                .thenReturn(List.of());
        AuditSearchService auditSearch = mock(AuditSearchService.class);
        when(auditSearch.search(eq(TENANT), any())).thenReturn(
                new AuditSearchService.SearchResult(List.of(),
                        "quickwit", false, true));
        var overview = new SlaOverviewService(instances, audits,
                auditSearch).overview(TENANT, 4, now);
        assertTrue(overview.auditHasMore());
        assertEquals("projection", overview.auditFreshness());
        assertFalse(overview.auditDegraded());
    }

    /** CLOSE 5: no-header semantics, alias conflict, param bounds. */
    @Test
    void headerSemanticsAndParameterBounds() throws Exception {
        // No identity headers: shared dev-header/system semantics,
        // default tenant (not a 403) — documented, not fail-closed.
        mockMvc.perform(get("/api/sla/dashboard/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").exists());
        // Conflicting tenant alias headers: 400 from the filter.
        MockMvc filtered = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new TenantHeaderFilter()).build();
        filtered.perform(get("/api/sla/dashboard/overview")
                        .header("X-User", "olivia")
                        .header("X-Tenant", TENANT)
                        .header("X-Tenant-Id", "other-tenant")
                        .header("X-Groups", "access-slas"))
                .andExpect(status().isBadRequest());
        // Out-of-range params: 422, never silently clamped.
        for (String path : List.of(
                "/api/sla/dashboard/overview?atRiskWithinHours=-1",
                "/api/sla/dashboard/overview?atRiskWithinHours=721",
                "/api/sla/urgency/inbox?limit=0",
                "/api/sla/urgency/inbox?limit=201",
                "/api/sla/urgency/inbox?atRiskWithinHours=-5")) {
            mockMvc.perform(get(path)
                            .header("X-User", "olivia")
                            .header("X-Tenant", TENANT)
                            .header("X-Groups", "access-slas"))
                    .andExpect(status().isUnprocessableEntity());
        }
        // Bad templateKey over HTTP: 422.
        mockMvc.perform(post("/api/sla/escalation-templates/expand")
                        .header("X-User", "olivia")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateKey\":\"a,b\"}"))
                .andExpect(status().isUnprocessableEntity());
    }

    private SlaInstanceEntity instance(String tenant, String definitionKey,
                                       String scopeType, String state,
                                       Instant reactionDue,
                                       Instant completionDue,
                                       boolean reactionBreached,
                                       boolean completionBreached) {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId(tenant);
        instance.setDefinitionKey(definitionKey);
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot("{}");
        instance.setScopeType(scopeType);
        instance.setScopeId("scope-" + System.nanoTime());
        instance.setState(state);
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(now.minus(5, ChronoUnit.HOURS));
        instance.setReactionDue(reactionDue);
        instance.setCompletionDue(completionDue);
        instance.setReactionBreached(reactionBreached);
        instance.setCompletionBreached(completionBreached);
        return instance;
    }
}
