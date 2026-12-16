package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.example.spike.sla.api.SlaDashboardView;
import com.example.spike.sla.application.SlaDashboardService;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** SLA-06 dashboard aggregation, tenant isolation and permission. */
@SpringBootTest
class SlaDashboardTest {

    private static final String TENANT = "dash-tenant";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private SlaDashboardService dashboardService;
    @Autowired
    private SlaInstanceRepository instanceRepository;
    @Autowired
    private SlaAuditRepository auditRepository;

    private MockMvc mockMvc;
    private Instant now;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        now = Instant.now();
        if (!instanceRepository.findByTenantIdOrderByIdDesc(TENANT).isEmpty()) {
            return;
        }
        // at-risk (completion due in 1h), breached active, completed breached,
        // suspended (not at-risk), far-future active, other-tenant noise.
        save("loanSla", ScopeTypes.TASK, InstanceStates.ACTIVE, null,
                now.plus(1, ChronoUnit.HOURS), false, false);
        SlaInstanceEntity breached = save("loanSla", ScopeTypes.TASK, InstanceStates.ACTIVE,
                now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS), true, true);
        save("caseSla", ScopeTypes.CASE, InstanceStates.COMPLETED, null,
                now.minus(3, ChronoUnit.HOURS), false, true);
        save("caseSla", ScopeTypes.CASE, InstanceStates.SUSPENDED, null,
                now.plus(30, ChronoUnit.MINUTES), false, false);
        save("loanSla", ScopeTypes.BPMN, InstanceStates.ACTIVE, null,
                now.plus(72, ChronoUnit.HOURS), false, false);
        auditRepository.save(new SlaAuditEntity(TENANT, breached.getId(),
                AuditEventTypes.COMPLETION_BREACHED, null, "test breach"));
        SlaInstanceEntity other = instance(TENANT + "-other", "loanSla", ScopeTypes.TASK,
                InstanceStates.ACTIVE, null, now.plus(1, ChronoUnit.HOURS), true, true);
        instanceRepository.save(other);
    }

    @Test
    void aggregatesKpisByDefinitionAndScope() {
        SlaDashboardView view = dashboardService.dashboard(TENANT, 4, now);

        assertEquals(5, view.kpis().total());
        assertEquals(3, view.kpis().active());
        assertEquals(1, view.kpis().suspended());
        assertEquals(1, view.kpis().completed());
        assertEquals(2, view.kpis().breached());
        assertEquals(1, view.kpis().atRisk());
        assertEquals(40.0, view.kpis().breachRatePercent());

        var loan = view.byDefinition().stream()
                .filter(d -> d.definitionKey().equals("loanSla")).findFirst().orElseThrow();
        assertEquals(3, loan.total());
        assertEquals(1, loan.breached());
        assertEquals(1, loan.atRisk());
        var caseScope = view.byScope().stream()
                .filter(s -> s.scopeType().equals(ScopeTypes.CASE)).findFirst().orElseThrow();
        assertEquals(2, caseScope.total());
        assertEquals(1, caseScope.completed());

        assertEquals(1, view.atRisk().size());
        assertEquals("COMPLETION", view.atRisk().get(0).dueKind());
        assertTrue(view.atRisk().get(0).minutesRemaining() >= 58
                && view.atRisk().get(0).minutesRemaining() <= 60);
        assertEquals(1, view.recentBreaches().size());
        assertEquals("loanSla", view.recentBreaches().get(0).definitionKey());
    }

    @Test
    void dashboardEndpointRequiresPermissionAndIsolatesTenant() throws Exception {
        mockMvc.perform(get("/api/sla/dashboard")
                        .header("X-User", "olivia").header("X-Tenant", TENANT)
                        .header("X-Groups", "access-slas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kpis.total").value(5))
                .andExpect(jsonPath("$.kpis.atRisk").value(1))
                .andExpect(jsonPath("$.byDefinition").isArray())
                .andExpect(jsonPath("$.atRisk[0].definitionKey").value("loanSla"));

        mockMvc.perform(get("/api/sla/dashboard")
                        .header("X-User", "olivia").header("X-Tenant", "dash-empty-tenant")
                        .header("X-Groups", "access-slas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kpis.total").value(0));

        mockMvc.perform(get("/api/sla/dashboard")
                        .header("X-User", "mallory").header("X-Tenant", TENANT)
                        .header("X-Groups", "users"))
                .andExpect(status().isForbidden());
    }

    private SlaInstanceEntity save(String definitionKey, String scopeType, String state,
                                   Instant reactionDue, Instant completionDue,
                                   boolean reactionBreached, boolean completionBreached) {
        return instanceRepository.save(instance(TENANT, definitionKey, scopeType, state,
                reactionDue, completionDue, reactionBreached, completionBreached));
    }

    private SlaInstanceEntity instance(String tenant, String definitionKey, String scopeType,
                                       String state, Instant reactionDue, Instant completionDue,
                                       boolean reactionBreached, boolean completionBreached) {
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
