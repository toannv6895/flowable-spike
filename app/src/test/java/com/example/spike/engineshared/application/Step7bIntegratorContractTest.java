package com.example.spike.engineshared.application;

import com.example.spike.bpmn.application.BpmnRuntimeService;
import com.example.spike.cmmn.application.CmmnRuntimeService;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.example.spike.bpmn.api.BpmnExecution;
import com.example.spike.cmmn.api.CmmnExecution;
import com.example.spike.engineshared.infrastructure.persistence.ModelingDefinitionEntity;
import com.example.spike.engineshared.infrastructure.persistence.ModelingDefinitionRepository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Step 7b integrator checkpoint: the cluster-B contracts
 * (BpmnExecution, CmmnExecution, latestReferenceRow) delegate
 * verbatim. latestReferenceRow is the raw repository read the
 * search/ABAC policy-key scans ran before 7b — tenant verbatim, no
 * seed materialisation, no content parse — so broken content still
 * yields its raw text and a missing definition is simply absent.
 */
class Step7bIntegratorContractTest {

    @Test
    void latestReferenceRowIsRawTenantVerbatimRead() {
        ModelingDefinitionRepository repository =
                mock(ModelingDefinitionRepository.class);
        ModelingDefinitionEntity row = new ModelingDefinitionEntity(
                "tenant-a", "cmmn", "k1", "Name", 4,
                "{broken json \"securityPolicyKey\":\"p1\"",
                "<xml securityPolicyKey=\"p2\"/>",
                Instant.parse("2026-12-23T00:00:00Z"));
        when(repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        "tenant-a", "cmmn", "k1"))
                .thenReturn(Optional.of(row));
        when(repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        "tenant-b", "cmmn", "k1"))
                .thenReturn(Optional.empty());
        ModelingDefinitionService adapter =
                new ModelingDefinitionService(repository, null, null);

        var found = adapter.latestReferenceRow("tenant-a", "cmmn", "k1");
        assertTrue(found.isPresent());
        assertEquals("cmmn", found.get().type());
        assertEquals("k1", found.get().key());
        assertEquals(4, found.get().version());
        // Raw text, byte-identical: no parse, no re-serialisation.
        assertEquals("{broken json \"securityPolicyKey\":\"p1\"",
                found.get().contentJson());
        assertEquals("<xml securityPolicyKey=\"p2\"/>", found.get().xml());
        // Another tenant's definition is absent, never leaked.
        assertTrue(adapter.latestReferenceRow("tenant-b", "cmmn", "k1")
                .isEmpty());
        // Raw repository read only: no seed materialisation, no
        // content parse on the way (broken JSON above proves it).
    }

    @Test
    void bpmnExecutionDelegatesStartAndCompleteVerbatim() {
        BpmnRuntimeService runtime = mock(BpmnRuntimeService.class);
        Map<String, Object> variables = Map.of("amount", 10);
        when(runtime.start("tenant-a", "proc", variables,
                Set.of("group-a"), "alice"))
                .thenReturn(new BpmnRuntimeService.StartResult(
                        "pi-1", "proc", List.of("warn")));
        when(runtime.completeTask("tenant-a", "task-1", variables))
                .thenReturn(new BpmnRuntimeService.CompleteTaskResult(
                        "task-1", true));
        BpmnExecution execution = runtime;

        BpmnExecution.StartResult started = execution.start(
                "tenant-a", "proc", variables, Set.of("group-a"), "alice");
        assertEquals("pi-1", started.processInstanceId());
        assertEquals("proc", started.processDefinitionKey());
        assertEquals(List.of("warn"), started.warnings());
        BpmnExecution.CompleteTaskResult completed =
                execution.completeTask("tenant-a", "task-1", variables);
        assertEquals("task-1", completed.taskId());
        assertTrue(completed.completed());
        verify(runtime).start("tenant-a", "proc", variables,
                Set.of("group-a"), "alice");
        verify(runtime).completeTask("tenant-a", "task-1", variables);
    }

    @Test
    void cmmnExecutionDelegatesStartAndTerminateVerbatim() {
        CmmnRuntimeService runtime = mock(CmmnRuntimeService.class);
        Map<String, Object> variables = Map.of("businessKey", "BK-1");
        when(runtime.start("tenant-a", "case", variables,
                Set.of("group-a"), "alice"))
                .thenReturn(new CmmnRuntimeService.StartResult(
                        "ci-1", "case", List.of(), "SEQ-1", "BK-1"));
        Map<String, Object> terminated =
                Map.of("caseInstanceId", "ci-1", "terminated", true);
        when(runtime.terminateCase("tenant-a", "ci-1"))
                .thenReturn(terminated);
        CmmnExecution execution = runtime;

        CmmnExecution.StartResult started = execution.start(
                "tenant-a", "case", variables, Set.of("group-a"), "alice");
        assertEquals("ci-1", started.caseInstanceId());
        assertEquals("case", started.caseDefinitionKey());
        assertEquals(List.of(), started.warnings());
        assertEquals("SEQ-1", started.sequenceValue());
        assertEquals("BK-1", started.businessKey());
        assertSame(terminated,
                execution.terminateCase("tenant-a", "ci-1"));
        verify(runtime).start("tenant-a", "case", variables,
                Set.of("group-a"), "alice");
        verify(runtime).terminateCase("tenant-a", "ci-1");
    }
}
