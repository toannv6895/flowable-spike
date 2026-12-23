package com.example.spike.hub.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.content.api.ContentQuery;
import com.example.spike.hub.api.HubException;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.web.api.HeaderAccessService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnManagementService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.history.HistoricProcessInstanceQuery;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.engine.runtime.ProcessInstanceQuery;
import org.flowable.job.api.DeadLetterJobQuery;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.Test;

/**
 * hub-inspect-2 cluster A pins: k-source merge window + page-too-
 * deep, lower-bound honesty for q, direct job lookup (no fake
 * 404 beyond a list window), tenant-default predicate, and
 * object/list variables (recursive mask, caps, v2 version).
 */
class HubExactMergeVariableTest {

    private final HubSupport support =
            new HubSupport(mock(AuditTrail.class));

    private HeaderAccessService.Identity identity(String tenant) {
        var identity = mock(HeaderAccessService.Identity.class);
        when(identity.userId()).thenReturn("operator");
        when(identity.effectiveTenant()).thenReturn(tenant);
        when(identity.groups()).thenReturn(Set.of("access-hub"));
        return identity;
    }

    // --- merge window ------------------------------------------------

    @Test
    void pageTooDeepIs400() {
        assertThat(support.window(49, 200).window()).isEqualTo(10000);
        assertThatThrownBy(() -> support.window(50, 200))
                .isInstanceOfSatisfying(HubException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getMessage())
                            .contains("page too deep");
                });
    }

    @Test
    void queryFilterTotalIsLowerBoundBeyondWindow() {
        var runtime = mock(RuntimeService.class);
        var history = mock(HistoryService.class);
        var query = mock(ProcessInstanceQuery.class, RETURNS_SELF);
        var instance = mock(ProcessInstance.class);
        when(instance.getId()).thenReturn("proc-1");
        when(instance.getProcessDefinitionKey()).thenReturn("loan");
        when(runtime.createProcessInstanceQuery()).thenReturn(query);
        when(query.count()).thenReturn(5000L);
        when(query.listPage(0, 20)).thenReturn(List.of(instance));
        var historicQuery = mock(HistoricProcessInstanceQuery.class,
                RETURNS_SELF);
        when(history.createHistoricProcessInstanceQuery())
                .thenReturn(historicQuery);
        when(historicQuery.count()).thenReturn(0L);
        when(historicQuery.listPage(anyInt(), anyInt()))
                .thenReturn(List.of());
        var service = instances(runtime, history);

        var body = service.list(identity("default"),
                new HubInstanceService.ListRequest("process", null,
                        null, "loan", null, null, 0, 20));

        // q cannot be pushed exactly: total is the filtered
        // window size, flagged, never the engine count.
        assertThat(body).containsEntry("total", 1L)
                .containsEntry("truncated", true)
                .containsEntry("totalIsLowerBound", true)
                .containsEntry("scanLimit", null);
        // Tenant default = blank engine tenant predicate.
        verify(query).processInstanceWithoutTenantId();
    }

    @Test
    void runtimeHistoricDuplicateMakesTotalLowerBound() {
        // Verifier V-1: one instance transiently present in both
        // the runtime and historic sources (no status filter).
        // Rows dedupe to one (runtime wins); the engine count()
        // sum would report 2 as exact, so the total must drop to
        // the deduplicated window size flagged lower-bound.
        var runtime = mock(RuntimeService.class);
        var history = mock(HistoryService.class);
        var query = mock(ProcessInstanceQuery.class, RETURNS_SELF);
        var instance = mock(ProcessInstance.class);
        when(instance.getId()).thenReturn("proc-dup");
        when(instance.getProcessDefinitionKey()).thenReturn("loan");
        when(runtime.createProcessInstanceQuery()).thenReturn(query);
        when(query.count()).thenReturn(1L);
        when(query.listPage(0, 20)).thenReturn(List.of(instance));
        var historicQuery = mock(HistoricProcessInstanceQuery.class,
                RETURNS_SELF);
        var historic = mock(HistoricProcessInstance.class);
        when(historic.getId()).thenReturn("proc-dup");
        when(historic.getProcessDefinitionKey()).thenReturn("loan");
        when(history.createHistoricProcessInstanceQuery())
                .thenReturn(historicQuery);
        when(historicQuery.count()).thenReturn(1L);
        when(historicQuery.listPage(anyInt(), anyInt()))
                .thenReturn(List.of(historic));
        var service = instances(runtime, history);

        var body = service.list(identity("default"),
                new HubInstanceService.ListRequest("process", null,
                        null, null, null, null, 0, 20));

        assertThat((List<?>) body.get("items")).hasSize(1);
        assertThat(body).containsEntry("total", 1L)
                .containsEntry("truncated", true)
                .containsEntry("totalIsLowerBound", true);
    }

    @Test
    void namedTenantUsesTenantPredicateAndPostFilterDropsForeign() {
        var runtime = mock(RuntimeService.class);
        var history = mock(HistoryService.class);
        var query = mock(ProcessInstanceQuery.class, RETURNS_SELF);
        var foreign = mock(ProcessInstance.class);
        when(foreign.getId()).thenReturn("proc-foreign");
        when(foreign.getTenantId()).thenReturn("other-tenant");
        when(runtime.createProcessInstanceQuery()).thenReturn(query);
        when(query.count()).thenReturn(1L);
        when(query.listPage(0, 20)).thenReturn(List.of(foreign));
        var historicQuery = mock(HistoricProcessInstanceQuery.class,
                RETURNS_SELF);
        when(history.createHistoricProcessInstanceQuery())
                .thenReturn(historicQuery);
        when(historicQuery.count()).thenReturn(0L);
        when(historicQuery.listPage(anyInt(), anyInt()))
                .thenReturn(List.of());
        var service = instances(runtime, history);

        var body = service.list(identity("tenant-a"),
                new HubInstanceService.ListRequest("process", null,
                        null, null, null, null, 0, 20));

        verify(query).processInstanceTenantId("tenant-a");
        // Post-filter belt dropped the foreign row even though
        // the (mocked) engine returned it; total follows rows.
        assertThat(body).containsEntry("total", 0L);
        assertThat((List<?>) body.get("items")).isEmpty();
    }

    // --- job direct lookup --------------------------------------------

    @Test
    void jobDetailUsesDirectIdLookup() {
        var management = mock(ManagementService.class);
        var query = mock(DeadLetterJobQuery.class, RETURNS_SELF);
        var job = mock(Job.class);
        when(management.createDeadLetterJobQuery()).thenReturn(query);
        when(query.singleResult()).thenReturn(job);
        when(job.getId()).thenReturn("old-job");
        when(job.getTenantId()).thenReturn(null);
        when(job.getScopeType()).thenReturn(null);
        var service = new HubJobService(support, management,
                mock(CmmnManagementService.class));

        var body = service.detail(identity("default"), "bpmn",
                "deadletter", "old-job");

        assertThat(body).containsEntry("id", "old-job");
        verify(query).jobId("old-job");
        verify(query).jobWithoutTenantId();
    }

    @Test
    void jobDetailOtherTenantIs404() {
        var management = mock(ManagementService.class);
        var query = mock(DeadLetterJobQuery.class, RETURNS_SELF);
        var job = mock(Job.class);
        when(management.createDeadLetterJobQuery()).thenReturn(query);
        when(query.singleResult()).thenReturn(job);
        when(job.getTenantId()).thenReturn("other-tenant");
        var service = new HubJobService(support, management,
                mock(CmmnManagementService.class));

        assertThatThrownBy(() -> service.detail(identity("tenant-a"),
                "bpmn", "deadletter", "job-1"))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404));
        verify(query).jobTenantId("tenant-a");
    }

    // --- object/list variables -----------------------------------------

    @Test
    void nestedSecretKeysAreMaskedAtEveryLevel() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customer", "Alice");
        payload.put("apiToken", "nested-secret-value");
        payload.put("lines", List.of(
                Map.of("sku", "A1", "password", "line-secret"),
                Map.of("sku", "B2", "qty", 3)));
        var view = support.variablesView(Map.of("payload", payload));

        String rendered = String.valueOf(view.get("payload"));
        assertThat(rendered).contains("Alice").contains("A1")
                .contains(HubConstants.MASKED_VALUE)
                .doesNotContain("nested-secret-value")
                .doesNotContain("line-secret");
        assertThat(String.valueOf(
                support.fullVariableValue(payload)))
                .doesNotContain("nested-secret-value");
    }

    @Test
    void nonJsonObjectRendersTypeOnlyNeverToString() {
        Object value = new StringBuilder("leaky-content");
        assertThat(String.valueOf(support.fullVariableValue(value)))
                .contains("StringBuilder")
                .doesNotContain("leaky-content");
    }

    @Test
    void longNestedTextMarksVariableTruncated() {
        Map<String, Object> variables = Map.of("payload",
                Map.of("note", "x".repeat(2500)));
        assertThat(support.truncatedVariableNames(variables))
                .containsExactly("payload");
        assertThat(HubSupport.isTruncatedWriteBack(
                variables.get("payload"),
                Map.of("note", "x".repeat(2000) + "…"))).isTrue();
    }

    @Test
    void normalizeAcceptsObjectListAndRejectsCaps() {
        Object normalized = support.normalizeVariableValue(Map.of(
                "amount", 12, "ratio", 1.5,
                "lines", List.of(Map.of("qty", 2L))));
        assertThat(normalized).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) normalized;
        assertThat(map.get("amount")).isEqualTo(12L);
        assertThat(map.get("ratio")).isEqualTo(1.5);

        Object deep = Map.of("a", Map.of("b", Map.of("c",
                Map.of("d", Map.of("e", Map.of("f", 1))))));
        assertThatThrownBy(() -> support.normalizeVariableValue(deep))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> support.normalizeVariableValue(
                Map.of("", 1)))
                .isInstanceOf(HubException.class);
        assertThatThrownBy(() -> support.normalizeVariableValue(
                Double.NaN))
                .isInstanceOf(HubException.class);
        assertThatThrownBy(() -> support.normalizeVariableValue(
                "x".repeat(HubConstants.MAX_VARIABLE_SERIALIZED + 1)))
                .isInstanceOf(HubException.class);
    }

    @Test
    void versionTokenV2StableAcrossMapOrder() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("b", 2);
        first.put("a", List.of(1, "x"));
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("a", List.of(1L, "x"));
        second.put("b", 2L);
        assertThat(support.variableVersion(first))
                .startsWith("v2:")
                .isEqualTo(support.variableVersion(second));
        assertThat(support.variableVersion("text"))
                .startsWith("v2:")
                .isNotEqualTo(support.variableVersion(first));
    }

    private HubInstanceService instances(RuntimeService runtime,
                                         HistoryService history) {
        return new HubInstanceService(support, runtime, history,
                mock(TaskService.class), mock(CmmnRuntimeService.class),
                mock(CmmnHistoryService.class),
                mock(CmmnTaskService.class), mock(ContentQuery.class));
    }
}
