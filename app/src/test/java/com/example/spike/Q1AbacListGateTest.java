package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.example.spike.assignment.api.AssignmentTargets;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.content.api.ContentFileService;
import com.example.spike.form.api.FormTasks;
import com.example.spike.identity.api.CanonicalMembership;
import com.example.spike.search.api.SearchIndexing;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.AbacModels;
import com.example.spike.security.api.SecurityPolicies;
import com.example.spike.sla.api.SlaWorkQuery;
import com.example.spike.work.application.WorkInstanceService;
import com.example.spike.work.application.WorkTaskService;
import com.example.spike.work.infrastructure.persistence
        .WorkTaskHistoryRepository;

/**
 * Q1-fix regression (QA1 major): a tenant with no ABAC policy keys
 * must still pass the no-policy gate on every Work list fast path
 * (tasks / instances / completed cases / completed processes).
 * Warn allows + counts once per list request; enforce returns an
 * empty list with zero counts (detail stays 403); a defined
 * policy still allows its rows.
 */
@SpringBootTest
class Q1AbacListGateTest {

    @Autowired private TaskService taskService;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private FormTasks formTasks;
    @Autowired private SlaWorkQuery slaWorkQuery;
    @Autowired private CanonicalMembership membership;
    @Autowired private AssignmentTargets assignmentTargets;
    @Autowired private RuntimeService runtimeService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private ContentFileService contentService;
    @Autowired private SearchIndexing searchIndexing;
    @Autowired private HistoryService historyService;
    @Autowired private WorkTaskHistoryRepository taskHistory;
    @Autowired private AuditTrail audit;
    @Autowired private RepositoryService repositoryService;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnHistoryService cmmnHistoryService;

    private WorkTaskService tasks(SecurityPolicies policies,
                                  AbacAccess abac) {
        return new WorkTaskService(taskService, cmmnTaskService,
                formTasks, slaWorkQuery, membership,
                assignmentTargets, policies, abac, runtimeService,
                cmmnRuntimeService, contentService, searchIndexing,
                historyService, taskHistory, audit);
    }

    private WorkInstanceService instances(SecurityPolicies policies,
                                          AbacAccess abac) {
        return new WorkInstanceService(runtimeService,
                repositoryService, cmmnRuntimeService,
                cmmnRepositoryService, policies, abac, membership,
                slaWorkQuery, taskService, cmmnTaskService,
                cmmnHistoryService, historyService);
    }

    private String seedTask(String tag) {
        String tenant = "q1fix-" + tag + "-" + System.nanoTime();
        Task task = taskService.newTask();
        task.setName("q1fix " + tag);
        task.setTenantId(tenant);
        task.setAssignee("alice");
        taskService.saveTask(task);
        return tenant;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(
            Map<String, Object> view) {
        return (List<Map<String, Object>>) view.get("items");
    }

    @Test
    void warnModeTaskListPassesGateOnceAndShowsRows() {
        String tenant = seedTask("warn");
        SecurityPolicies policies = mock(SecurityPolicies.class);
        when(policies.noPolicyAllows(anyString(), anyString(),
                anyString())).thenReturn(true);
        AbacAccess abac = mock(AbacAccess.class);
        when(abac.hasAnyPolicyKeys(anyString(), any(String[].class)))
                .thenReturn(false);
        Map<String, Object> view = tasks(policies, abac).tasks(tenant,
                null, "open", "alice", Set.of(), 0, 20, null, null,
                null);
        assertThat(items(view)).hasSize(1);
        assertThat(view.get("total")).isEqualTo(1);
        verify(policies, times(1)).noPolicyAllows(eq(tenant),
                eq("alice"), eq("task.view"));
    }

    @Test
    void enforceModeTaskListIsEmptyWithZeroCounts() {
        String tenant = seedTask("enforce");
        SecurityPolicies policies = mock(SecurityPolicies.class);
        when(policies.noPolicyAllows(anyString(), anyString(),
                anyString())).thenReturn(false);
        AbacAccess abac = mock(AbacAccess.class);
        when(abac.hasAnyPolicyKeys(anyString(), any(String[].class)))
                .thenReturn(false);
        Map<String, Object> view = tasks(policies, abac).tasks(tenant,
                null, "open", "alice", Set.of(), 0, 20, null, null,
                null);
        assertThat(items(view)).isEmpty();
        assertThat(view.get("total")).isEqualTo(0);
        @SuppressWarnings("unchecked")
        Map<String, Integer> counts =
                (Map<String, Integer>) view.get("counts");
        assertThat(counts.values()).allMatch(v -> v == 0);
        verify(policies, times(1)).noPolicyAllows(eq(tenant),
                eq("alice"), eq("task.view"));
    }

    @Test
    void policyAllowTaskListStillShowsRows() {
        String tenant = seedTask("policy");
        SecurityPolicies policies = mock(SecurityPolicies.class);
        when(policies.allowsPermission(anyString(), anyString(), any(),
                any(), anyString(), any())).thenReturn(true);
        AbacAccess abac = mock(AbacAccess.class);
        when(abac.hasAnyPolicyKeys(anyString(), any(String[].class)))
                .thenReturn(true);
        when(abac.variablePolicyKeysByOwner()).thenReturn(Map.of());
        when(abac.historicVariablePolicyKeysByOwner())
                .thenReturn(Map.of());
        when(abac.policyKeysForDefinition(anyString(), anyString(),
                any())).thenReturn(Set.of("policy1"));
        when(abac.forTask(anyString(), any(), anyBoolean()))
                .thenReturn(new AbacModels.ResourceContext("task",
                        "x", null, null, "alice", List.of(), List.of(),
                        List.of(), List.of(), null, Map.of(),
                        Set.of("policy1")));
        Map<String, Object> view = tasks(policies, abac).tasks(tenant,
                null, "open", "alice", Set.of(), 0, 20, null, null,
                null);
        assertThat(items(view)).hasSize(1);
        verify(policies, never()).noPolicyAllows(anyString(),
                anyString(), anyString());
    }

    @Test
    void enforceModeInstanceAndCompletedListsAreGated() {
        String tenant = "q1fix-inst-" + System.nanoTime();
        SecurityPolicies policies = mock(SecurityPolicies.class);
        when(policies.noPolicyAllows(anyString(), anyString(),
                anyString())).thenReturn(false);
        AbacAccess abac = mock(AbacAccess.class);
        when(abac.hasAnyPolicyKeys(anyString(), any(String[].class)))
                .thenReturn(false);
        WorkInstanceService service = instances(policies, abac);
        Map<String, Object> open = service.instances(tenant, "alice",
                Set.of(), 0, 20, null, null, null, "open");
        assertThat(items(open)).isEmpty();
        assertThat(open.get("total")).isEqualTo(0);
        @SuppressWarnings("unchecked")
        Map<String, Integer> filterCounts =
                (Map<String, Integer>) open.get("filterCounts");
        assertThat(filterCounts.values()).allMatch(v -> v == 0);
        Map<String, Object> completed = service.caseInstances(tenant,
                "alice", Set.of(), 0, 20, null, "completed");
        assertThat(items(completed)).isEmpty();
        assertThat(completed.get("total")).isEqualTo(0);
        // Gate was actually consulted on every list path (the QA1
        // bypass consulted it zero times).
        // Once for the open list + once for the completed chip
        // sub-list, per kind — never per row, never zero (bypass).
        verify(policies, times(2)).noPolicyAllows(eq(tenant),
                eq("alice"), eq("process.view"));
        verify(policies, times(2)).noPolicyAllows(eq(tenant),
                eq("alice"), eq("case.view"));
    }

    @Test
    void warnModeInstanceListConsultsGate() {
        String tenant = "q1fix-inst-warn-" + System.nanoTime();
        SecurityPolicies policies = mock(SecurityPolicies.class);
        when(policies.noPolicyAllows(anyString(), anyString(),
                anyString())).thenReturn(true);
        AbacAccess abac = mock(AbacAccess.class);
        when(abac.hasAnyPolicyKeys(anyString(), any(String[].class)))
                .thenReturn(false);
        Map<String, Object> open = instances(policies, abac)
                .instances(tenant, "alice", Set.of(), 0, 20, null,
                        null, null, "open");
        assertThat(open.get("total")).isEqualTo(0);
        verify(policies, times(2)).noPolicyAllows(eq(tenant),
                eq("alice"), eq("process.view"));
        verify(policies, times(2)).noPolicyAllows(eq(tenant),
                eq("alice"), eq("case.view"));
    }
}
