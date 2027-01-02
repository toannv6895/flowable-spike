package com.example.spike.hub.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.content.api.ContentQuery;
import com.example.spike.hub.api.HubException;
import com.example.spike.hub.api.UnifiedAuditController;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.identity.api.IdentityDirectory;
import com.example.spike.web.api.HeaderAccessService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnManagementService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstanceQuery;
import org.flowable.engine.runtime.ProcessInstanceQuery;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.repository.ProcessDefinitionQuery;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.job.api.DeadLetterJobQuery;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Permanent regression pins for the 2026-12-23 hub-inspect-gov
 * architect/scout-hub P0/P1 slice: exact engine counts beyond the old merge cap,
 * bulk error sanitising, unknown job verb rejection without audit
 * pollution, definition suspend/activate repeat 409, audit export
 * truncation flags, and task assign/unassign/delegate.
 */
class HubOperatorRegressionTest {

    private final AuditTrail audit = mock(AuditTrail.class);
    private final HubSupport support = new HubSupport(audit);

    private HeaderAccessService.Identity identity() {
        var identity = mock(HeaderAccessService.Identity.class);
        when(identity.userId()).thenReturn("operator");
        when(identity.effectiveTenant()).thenReturn("default");
        when(identity.groups()).thenReturn(Set.of("access-hub"));
        return identity;
    }

    // --- merge-cap truncation --------------------------------------

    @Test
    void cappedProbeDistinguishesExactCapFromOverflow() {
        assertThat(HubSupport.capped(List.of(1, 2), 2).truncated())
                .isFalse();
        var overflow = HubSupport.capped(List.of(1, 2, 3), 2);
        assertThat(overflow.truncated()).isTrue();
        assertThat(overflow.items()).containsExactly(1, 2);
    }

    @Test
    void pageMarksTruncatedTotalAsLowerBound() {
        var rows = List.of(Map.<String, Object>of("id", "a"));
        var truncated = support.page(rows, 0, 20, true,
                HubConstants.DETAIL_CAP);
        assertThat(truncated)
                .containsEntry("total", 1)
                .containsEntry("truncated", true)
                .containsEntry("totalIsLowerBound", true)
                .containsEntry("scanLimit", HubConstants.DETAIL_CAP);
        var complete = support.page(rows, 0, 20);
        assertThat(complete)
                .containsEntry("truncated", false)
                .containsEntry("totalIsLowerBound", false);
    }

    @Test
    void instanceListTotalIsEngineCountBeyondOldCap() {
        // hub-inspect-2: no 2,000 scan cap; the window fetch is
        // (page+1)*perPage and total is the engine count().
        var runtime = mock(RuntimeService.class);
        var history = mock(HistoryService.class);
        var query = mock(ProcessInstanceQuery.class, RETURNS_SELF);
        var instance = mock(ProcessInstance.class);
        when(instance.getId()).thenReturn("proc-1");
        when(runtime.createProcessInstanceQuery()).thenReturn(query);
        when(query.count()).thenReturn(2501L);
        when(query.listPage(0, 20)).thenReturn(List.of(instance));
        var historicQuery = mock(HistoricProcessInstanceQuery.class,
                RETURNS_SELF);
        when(history.createHistoricProcessInstanceQuery())
                .thenReturn(historicQuery);
        when(historicQuery.count()).thenReturn(0L);
        when(historicQuery.listPage(anyInt(), anyInt()))
                .thenReturn(List.of());
        var service = instances(runtime, history, mock(TaskService.class),
                null);

        var body = service.list(identity(),
                new HubInstanceService.ListRequest("process", null, null,
                        null, null, null, 0, 20));

        assertThat(body).containsEntry("total", 2501L)
                .containsEntry("truncated", false)
                .containsEntry("totalIsLowerBound", false)
                .containsEntry("scanLimit", null);
        verify(query).listPage(0, 20);
    }

    // --- bulk error sanitising -------------------------------------

    @Test
    void instanceBulkDoesNotLeakRawEngineError() {
        var runtime = mock(RuntimeService.class);
        var query = mock(ProcessInstanceQuery.class, RETURNS_SELF);
        when(runtime.createProcessInstanceQuery()).thenReturn(query);
        when(query.singleResult()).thenThrow(new RuntimeException(
                "jdbc:postgresql://db.internal secret-detail"));
        var service = instances(runtime, mock(HistoryService.class),
                mock(TaskService.class), null);

        var body = service.bulk(identity(), "terminate", null,
                List.of(new HubInstanceService.BulkItem("process",
                        "proc-1")));

        var row = results(body).get(0);
        assertThat(row).containsEntry("ok", false)
                .containsEntry("error", "operation failed")
                .containsEntry("errorCode", null);
        assertThat(String.valueOf(row)).doesNotContain("secret-detail");
    }

    @Test
    void jobBulkDoesNotLeakRawEngineError() {
        var management = mock(ManagementService.class);
        var query = mock(DeadLetterJobQuery.class, RETURNS_SELF);
        when(management.createDeadLetterJobQuery()).thenReturn(query);
        when(query.singleResult()).thenThrow(
                new RuntimeException("db.internal secret-detail"));
        var service = new HubJobService(support, management,
                mock(CmmnManagementService.class));

        var body = service.bulk(identity(), "retry", null,
                List.of(new HubJobService.BulkItem("bpmn", "deadletter",
                        "job-1")));

        var row = results(body).get(0);
        assertThat(row).containsEntry("ok", false)
                .containsEntry("error", "operation failed")
                .containsEntry("errorCode", null);
        assertThat(String.valueOf(row)).doesNotContain("secret-detail");
    }

    // --- unknown job verb ------------------------------------------

    @Test
    void unknownJobVerbIs400WithoutAuditPollution() {
        var management = mock(ManagementService.class);
        var cmmnManagement = mock(CmmnManagementService.class);
        var service = new HubJobService(support, management,
                cmmnManagement);

        assertThatThrownBy(() -> service.action(identity(), "bpmn",
                "deadletter", "job-1",
                new HubJobService.ActionRequest("explode-everything",
                        null, null, null, null)))
                .isInstanceOfSatisfying(HubException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getMessage())
                            .doesNotContain("explode-everything");
                });
        verify(audit, never()).record(any(AuditTrail.AuditEvent.class));
        verify(audit, never()).record(anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString());
        verifyNoInteractions(management, cmmnManagement);
    }

    // --- definition suspend/activate repeat -------------------------

    @Test
    void definitionSuspendRepeatIs409() {
        var repository = mock(RepositoryService.class);
        stubDefinition(repository, true);
        var service = deployments(repository);

        assertThatThrownBy(() -> service.definitionAction(identity(),
                "def-1", "suspend"))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(409));
        verify(repository, never())
                .suspendProcessDefinitionById(anyString());
    }

    @Test
    void definitionActivateWhenNotSuspendedIs409() {
        var repository = mock(RepositoryService.class);
        stubDefinition(repository, false);
        var service = deployments(repository);

        assertThatThrownBy(() -> service.definitionAction(identity(),
                "def-1", "activate"))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(409));
        verify(repository, never())
                .activateProcessDefinitionById(anyString());
    }

    @Test
    void definitionSuspendFirstTimeStillWorks() {
        var repository = mock(RepositoryService.class);
        stubDefinition(repository, false);
        var service = deployments(repository);

        var body = service.definitionAction(identity(), "def-1",
                "suspend");

        assertThat(body).containsEntry("suspended", true);
        verify(repository).suspendProcessDefinitionById("def-1");
    }

    // --- audit export/query truncation ------------------------------

    @Test
    void auditExportReportsTruncationInHeaderJsonAndAuditDetail() {
        var reader = mock(AuditTrailReader.class);
        when(reader.query(eq("default"), any())).thenReturn(
                auditViews(AuditDefaults.MAX_EXPORT + 1));
        var controller = auditController(reader);

        var response = controller.export("json", null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, "operator", "default", "admin");

        assertThat(response.getHeaders()
                .getFirst("X-Audit-Truncated")).isEqualTo("true");
        assertThat(response.getHeaders()
                .getFirst("X-Audit-Has-More")).isEqualTo("true");
        assertThat(response.getBody())
                .contains("\"truncated\":true")
                .contains("\"hasMore\":true")
                .contains("\"rows\":" + AuditDefaults.MAX_EXPORT);
        var event = ArgumentCaptor.forClass(
                com.example.spike.audit.api.AuditTrail.AuditEvent.class);
        verify(audit).record(event.capture());
        assertThat(event.getValue().category())
                .isEqualTo(AuditDefaults.EXPORT);
        assertThat(event.getValue().action()).isEqualTo("audit.export");
        assertThat(event.getValue().detail())
                .contains("truncated=true").contains("hasMore=true");
    }

    @Test
    void auditExportCompleteIsNotMarkedTruncated() {
        var reader = mock(AuditTrailReader.class);
        when(reader.query(eq("default"), any()))
                .thenReturn(auditViews(3));
        var controller = auditController(reader);

        var response = controller.export("csv", null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, "operator", "default", "admin");

        assertThat(response.getHeaders()
                .getFirst("X-Audit-Truncated")).isEqualTo("false");
        assertThat(response.getHeaders()
                .getFirst("X-Audit-Has-More")).isEqualTo("false");
    }

    @Test
    void auditQueryReportsHasMore() {
        var reader = mock(AuditTrailReader.class);
        when(reader.query(eq("default"), any())).thenReturn(auditViews(6));
        var controller = auditController(reader);

        var body = controller.query(null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, 5, null, 0, "operator", "default", "admin");

        assertThat(body).containsEntry("hasMore", true);
        assertThat((List<?>) body.get("items")).hasSize(5);
    }

    // --- task assign/unassign/delegate ------------------------------

    @Test
    void assignTaskToKnownTenantUser() {
        var taskService = mock(TaskService.class);
        stubTask(taskService, "alice");
        var service = instances(mock(RuntimeService.class),
                mock(HistoryService.class), taskService, directory());

        service.action(identity(), "task", "task-1", "assign", null,
                "bob");

        verify(taskService).setAssignee("task-1", "bob");
    }

    @Test
    void assignTaskToGhostOrInactiveUserIs400() {
        var taskService = mock(TaskService.class);
        stubTask(taskService, "alice");
        var service = instances(mock(RuntimeService.class),
                mock(HistoryService.class), taskService, directory());

        assertThatThrownBy(() -> service.action(identity(), "task",
                "task-1", "assign", null, "ghost"))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.action(identity(), "task",
                "task-1", "assign", null, "carol"))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(400));
        verify(taskService, never()).setAssignee(anyString(),
                anyString());
    }

    @Test
    void assignTaskToCurrentAssigneeIs409AndUnassignWorks() {
        var taskService = mock(TaskService.class);
        stubTask(taskService, "alice");
        var service = instances(mock(RuntimeService.class),
                mock(HistoryService.class), taskService, directory());

        assertThatThrownBy(() -> service.action(identity(), "task",
                "task-1", "assign", null, "alice"))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(409));
        service.action(identity(), "task", "task-1", "unassign", null,
                null);
        verify(taskService).setAssignee("task-1", null);
    }

    @Test
    void delegateTaskRequiresReasonAndAnotherUser() {
        var taskService = mock(TaskService.class);
        stubTask(taskService, "alice");
        var service = instances(mock(RuntimeService.class),
                mock(HistoryService.class), taskService, directory());

        assertThatThrownBy(() -> service.action(identity(), "task",
                "task-1", "delegate", null, "bob"))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.action(identity(), "task",
                "task-1", "delegate", "cover", "alice"))
                .isInstanceOfSatisfying(HubException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(409));
        service.action(identity(), "task", "task-1", "delegate",
                "alice is away", "bob");
        verify(taskService).delegateTask("task-1", "bob");
    }

    @Test
    void assignOnProcessIs400NotFakeSuccess() {
        var service = instances(mock(RuntimeService.class),
                mock(HistoryService.class), mock(TaskService.class),
                directory());

        assertThatThrownBy(() -> service.action(identity(), "process",
                "proc-1", "assign", null, "bob"))
                .isInstanceOfSatisfying(HubException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getMessage()).contains("Only task");
                });
    }

    // --- helpers -----------------------------------------------------

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> results(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("results");
    }

    private HubInstanceService instances(RuntimeService runtime,
                                         HistoryService history,
                                         TaskService taskService,
                                         IdentityDirectory directory) {
        return new HubInstanceService(support, runtime, history,
                taskService, mock(CmmnRuntimeService.class),
                mock(CmmnHistoryService.class),
                mock(CmmnTaskService.class), mock(ContentQuery.class),
                directory);
    }

    private HubDeploymentService deployments(
            RepositoryService repository) {
        return new HubDeploymentService(support, repository,
                mock(RuntimeService.class),
                mock(CmmnRepositoryService.class),
                mock(CmmnRuntimeService.class));
    }

    private void stubDefinition(RepositoryService repository,
                                boolean suspended) {
        var query = mock(ProcessDefinitionQuery.class, RETURNS_SELF);
        var definition = mock(ProcessDefinition.class);
        when(repository.createProcessDefinitionQuery()).thenReturn(query);
        when(query.singleResult()).thenReturn(definition);
        when(definition.isSuspended()).thenReturn(suspended);
        when(definition.getTenantId()).thenReturn(null);
        when(definition.getKey()).thenReturn("loan");
        when(definition.getVersion()).thenReturn(1);
    }

    private void stubTask(TaskService taskService, String assignee) {
        var query = mock(TaskQuery.class, RETURNS_SELF);
        var task = mock(Task.class);
        when(taskService.createTaskQuery()).thenReturn(query);
        when(query.singleResult()).thenReturn(task);
        when(task.getId()).thenReturn("task-1");
        when(task.getTenantId()).thenReturn(null);
        when(task.getAssignee()).thenReturn(assignee);
        when(task.getOwner()).thenReturn(null);
        when(task.getScopeId()).thenReturn(null);
        when(task.getProcessInstanceId()).thenReturn("proc-1");
        when(task.getDelegationState()).thenReturn(null);
    }

    private IdentityDirectory directory() {
        var directory = mock(IdentityDirectory.class);
        when(directory.users("default")).thenReturn(Map.of("items",
                List.of(
                        Map.of("id", "alice", "active", true),
                        Map.of("id", "bob", "active", true),
                        Map.of("id", "carol", "active", false))));
        return directory;
    }

    private UnifiedAuditController auditController(
            AuditTrailReader reader) {
        var access = mock(HeaderAccessService.class);
        var identity = mock(HeaderAccessService.Identity.class);
        when(identity.userId()).thenReturn("operator");
        when(identity.effectiveTenant()).thenReturn("default");
        when(identity.groups()).thenReturn(Set.of("admin"));
        when(access.identity(any(), any(), any())).thenReturn(identity);
        return new UnifiedAuditController(audit, reader, access);
    }

    private List<AuditTrailReader.AuditView> auditViews(int count) {
        List<AuditTrailReader.AuditView> views = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            views.add(new AuditTrailReader.AuditView((long) i, "default",
                    "HUB", "instance.terminate", "USER", "operator",
                    "hubInstance", "proc-" + i, "SUCCESS", null, null,
                    null, null, null, null, null, null,
                    "2026-12-23T00:00:00Z"));
        }
        return views;
    }
}
