package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.assignment.api.AssignmentModels;
import com.example.spike.assignment.api.AssignmentTargets;
import com.example.spike.assignment.api.AuthorityEnforcement;
import com.example.spike.assignment.application.AssignmentModelScanner;
import com.example.spike.assignment.application.AssignmentValidationPortAdapter;
import com.example.spike.assignment.application.AuthorityPortAdapter;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.application.AuditPortAdapter;
import com.example.spike.engineshared.api.AbacPort;
import com.example.spike.engineshared.api.AssignmentValidationPort;
import com.example.spike.engineshared.api.AuditPort;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.design.application.EngineValidationService;
import com.example.spike.bpmn.api.BpmnValidation;
import com.example.spike.cmmn.api.CmmnValidation;
import com.example.spike.dmn.api.DmnValidation;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.engineshared.api.EngineDefinitionWriter;
import com.example.spike.notification.api.SrReferenceKeyResolver;
import com.example.spike.notification.application.SrReferenceResolverPortAdapter;
import com.example.spike.security.abac.AbacPortAdapter;
import com.example.spike.security.api.AbacAccess;
import com.example.spike.security.api.AbacModels;
import com.example.spike.security.api.SecurityPolicies;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.application.ServiceReferencePortAdapter;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.common.engine.api.variable.VariableContainer;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Step 7c cluster C port semantics: ABAC resource conversion is
 * field-for-field (parent, variables, policy keys, references),
 * denial/audit/authority/resolver failures propagate verbatim,
 * assignment problems keep target-before-scan order with the
 * frozen ids, and the audit record maps field for field.
 * Behaviour pins, not new behaviour: every assertion matches the
 * pre-port code path it replaced.
 */
class Step7cClusterCPortTest {

    @Test
    void abacResourceRoundTripPreservesEveryField() {
        AbacAccess access = mock(AbacAccess.class);
        SecurityPolicies policies = mock(SecurityPolicies.class);
        var adapter = new AbacPortAdapter(access, policies);
        Task task = mock(Task.class);
        Map<String, Object> variables = Map.of("amount", 10);
        Set<String> policyKeys = Set.of("policy-a");
        List<String> candidates = List.of("group-a");
        var parent = new AbacModels.ParentContext("case", "case-1",
                "owner-p", "assignee-p", List.of("user-p"),
                List.of("group-p"), List.of("part-p"),
                List.of("watch-p"), "initiator-p");
        var context = new AbacModels.ResourceContext("task", "task-1",
                "def-key", "owner", "assignee", List.of("user-a"),
                candidates, List.of("part-a"), List.of("watch-a"),
                "initiator", variables, policyKeys, parent);
        when(access.forTask("tenant-a", task, true)).thenReturn(context);
        when(policies.enforce(anyString(), anyString(), any(), any(),
                anyString(), any())).thenReturn(List.of("warn-1"));

        AbacPort.AbacResource resource =
                adapter.forTask("tenant-a", task, true);
        assertThat(resource.resourceType()).isEqualTo("task");
        assertThat(resource.definitionKey()).isEqualTo("def-key");
        assertThat(resource.candidateGroups()).isSameAs(candidates);
        assertThat(resource.variables()).isSameAs(variables);
        assertThat(resource.policyKeys()).isSameAs(policyKeys);
        assertThat(resource.parent().resourceId()).isEqualTo("case-1");
        assertThat(resource.parent().initiator())
                .isEqualTo("initiator-p");

        List<String> warnings = adapter.enforce("tenant-a", "user-a",
                Set.of("group-a"), policyKeys, "complete", resource);
        assertThat(warnings).containsExactly("warn-1");
        var captor = ArgumentCaptor.forClass(
                AbacModels.ResourceContext.class);
        verify(policies).enforce(anyString(), anyString(), any(), any(),
                anyString(), captor.capture());
        AbacModels.ResourceContext back = captor.getValue();
        assertThat(back).isEqualTo(context);
        assertThat(back.variables()).isSameAs(variables);
        assertThat(back.policyKeys()).isSameAs(policyKeys);
        assertThat(back.parent()).isEqualTo(parent);
    }

    @Test
    void abacDenyAndCaseResourcePropagateVerbatim() {
        AbacAccess access = mock(AbacAccess.class);
        SecurityPolicies policies = mock(SecurityPolicies.class);
        var adapter = new AbacPortAdapter(access, policies);
        CaseInstance instance = mock(CaseInstance.class);
        var context = AbacModels.ResourceContext.empty("case", "case-9");
        when(access.forCase("tenant-a", instance)).thenReturn(context);
        assertThat(adapter.forCase("tenant-a", instance).resourceId())
                .isEqualTo("case-9");
        assertThat(adapter.forCase("tenant-a", instance).parent())
                .isNull();

        var deny = new EngineException("SECURITY_POLICY_FORBIDDEN",
                403, "denied");
        when(policies.enforce(anyString(), anyString(), any(), any(),
                anyString())).thenThrow(deny);
        assertThatThrownBy(() -> adapter.enforce("tenant-a", "user-a",
                Set.of(), Set.of("policy-a"), "case start"))
                .isSameAs(deny);
    }

    @Test
    void authorityDelegatesVerbatim() {
        AuthorityEnforcement enforcement =
                mock(AuthorityEnforcement.class);
        var adapter = new AuthorityPortAdapter(enforcement);
        Task task = mock(Task.class);
        Map<String, Object> vars = Map.of("amount", 5);
        adapter.enforceComplete("tenant-a", task, true, "user-a", vars);
        verify(enforcement).enforceComplete("tenant-a", task, true,
                "user-a", vars);

        var deny = new RuntimeException("authority denied");
        org.mockito.Mockito.doThrow(deny).when(enforcement)
                .enforceComplete(anyString(), any(), org.mockito
                        .ArgumentMatchers.anyBoolean(), anyString(), any());
        assertThatThrownBy(() -> adapter.enforceComplete("tenant-a",
                task, false, "user-a", vars)).isSameAs(deny);
    }

    @Test
    void assignmentProblemsKeepTargetBeforeScanOrder() {
        AssignmentModelScanner scanner =
                mock(AssignmentModelScanner.class);
        AssignmentTargets targets = mock(AssignmentTargets.class);
        var adapter = new AssignmentValidationPortAdapter(scanner,
                targets);
        when(scanner.scan(any(), anyString())).thenReturn(
                new AssignmentModelScanner.ScanResult(List.of(),
                        List.of("scan warning")));
        when(targets.validate(anyString(), any())).thenReturn(
                new AssignmentModels.ValidateView(false, List.of(
                        new AssignmentModels.Problem(null,
                                "unknown key", false, "error"),
                        new AssignmentModels.Problem(null,
                                "empty queue", true, "warning"))));

        var problems = adapter.validate("tenant-a", null, "<xml/>");
        assertThat(problems).extracting(
                        AssignmentValidationPort.Problem::id,
                        AssignmentValidationPort.Problem::severity,
                        AssignmentValidationPort.Problem::message)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(
                                "ASSIGNMENT_TARGET_INVALID", "error",
                                "unknown key"),
                        org.assertj.core.groups.Tuple.tuple(
                                "ASSIGNMENT_TARGET_EMPTY", "warning",
                                "empty queue"),
                        org.assertj.core.groups.Tuple.tuple(
                                "AUTHORITY_CONFIG_INCOMPLETE", "warning",
                                "scan warning"));
    }

    @Test
    void validationServiceMapsPortProblemsInOrder() {
        AssignmentValidationPort port =
                mock(AssignmentValidationPort.class);
        when(port.validate(anyString(), any(), anyString()))
                .thenReturn(List.of(
                        new AssignmentValidationPort.Problem(
                                "ASSIGNMENT_TARGET_INVALID", "error",
                                "bad"),
                        new AssignmentValidationPort.Problem(
                                "AUTHORITY_CONFIG_INCOMPLETE",
                                "warning", "scan")));
        var service = new EngineValidationService(
                mock(EngineDefinitionReader.class),
                mock(EngineDefinitionWriter.class),
                mock(BpmnValidation.class), mock(DmnValidation.class),
                mock(CmmnValidation.class), port);
        var problems = service.assignmentProblems("tenant-a", null,
                "<xml/>");
        assertThat(problems).extracting(p -> p.id() + "/" + p.severity()
                        + "/" + p.message())
                .containsExactly("ASSIGNMENT_TARGET_INVALID/error/bad",
                        "AUTHORITY_CONFIG_INCOMPLETE/warning/scan");
        assertThat(problems.get(0).isError()).isTrue();
    }

    @Test
    void auditRecordMapsFieldForFieldAndFailuresStay() {
        AuditTrail trail = mock(AuditTrail.class);
        var adapter = new AuditPortAdapter(trail);
        Map<String, Object> payload = Map.of("planItemDefinitionId",
                "item-1");
        when(trail.recordScoped(any(AuditTrail.ScopedAudit.class)))
                .thenReturn(42L);
        Long id = adapter.recordScoped(new AuditPort.AuditRecord(
                "tenant-a", AuditPort.SCOPE_CMMN, "case-1", "item-1",
                "def-1", "plan", "planned", "item-1", null, "user-a",
                payload, null));
        assertThat(id).isEqualTo(42L);
        var captor = ArgumentCaptor.forClass(
                AuditTrail.ScopedAudit.class);
        verify(trail).recordScoped(captor.capture());
        AuditTrail.ScopedAudit row = captor.getValue();
        assertThat(row.tenantId()).isEqualTo("tenant-a");
        assertThat(row.scopeType()).isEqualTo("cmmn");
        assertThat(row.scopeId()).isEqualTo("case-1");
        assertThat(row.subScopeId()).isEqualTo("item-1");
        assertThat(row.scopeDefinitionId()).isEqualTo("def-1");
        assertThat(row.type()).isEqualTo("plan");
        assertThat(row.subType()).isEqualTo("planned");
        assertThat(row.content()).isEqualTo("item-1");
        assertThat(row.creationType()).isNull();
        assertThat(row.creatorId()).isEqualTo("user-a");
        assertThat(row.payload()).isSameAs(payload);
        assertThat(row.correlationId()).isNull();

        // Persist failure: trail returns null, adapter passes it on
        // (business action not broken, as before).
        when(trail.recordScoped(any(AuditTrail.ScopedAudit.class)))
                .thenReturn(null);
        assertThat(adapter.recordScoped(new AuditPort.AuditRecord(
                "tenant-a", "cmmn", "case-1", null, null, "plan",
                "planned", null, null, null, null, null))).isNull();

        // Malformed entry still throws for the caller guard.
        var malformed = new IllegalArgumentException(
                "scoped audit is required");
        when(trail.recordScoped((AuditTrail.ScopedAudit) null))
                .thenThrow(malformed);
        assertThatThrownBy(() -> adapter.recordScoped(null))
                .isSameAs(malformed);
    }

    @Test
    void srResolverAndServiceReferenceDelegateVerbatim() {
        SrReferenceKeyResolver resolver =
                mock(SrReferenceKeyResolver.class);
        var srAdapter = new SrReferenceResolverPortAdapter(resolver);
        VariableContainer scope = mock(VariableContainer.class);
        when(resolver.resolve("${svc}", scope, "decision service"))
                .thenReturn("svc-a");
        assertThat(srAdapter.resolve("${svc}", scope,
                "decision service")).isEqualTo("svc-a");
        var failure = new IllegalStateException("not resolvable");
        when(resolver.resolve(anyString(), any(), anyString()))
                .thenThrow(failure);
        assertThatThrownBy(() -> srAdapter.resolve("${x}", scope,
                "decision service")).isSameAs(failure);

        ServiceDefinitionService definitions =
                mock(ServiceDefinitionService.class);
        var serviceAdapter = new ServiceReferencePortAdapter(
                definitions);
        when(definitions.exists("tenant-a", "svc-a")).thenReturn(true);
        when(definitions.exists("", "svc-a")).thenReturn(false);
        assertThat(serviceAdapter.exists("tenant-a", "svc-a")).isTrue();
        assertThat(serviceAdapter.exists("", "svc-a")).isFalse();
        verify(definitions).exists("", "svc-a");
    }
}
