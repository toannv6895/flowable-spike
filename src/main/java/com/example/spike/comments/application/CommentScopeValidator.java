package com.example.spike.comments.application;

import com.example.spike.comments.domain.CommentConstants;
import com.example.spike.comments.domain.CommentException;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.springframework.stereotype.Component;

/**
 * Fail-closed scope check: a comment thread may only hang off a task,
 * case or process instance that exists in the caller's tenant
 * (runtime or historic — commenting on finished work stays possible).
 * A scope of another tenant and a scope that does not exist are the
 * same 404, so ids cannot be probed across tenants. The platform
 * default tenant also owns blank-tenant engine rows, as in Work.
 *
 * <p>This is tenant isolation, not per-instance ABAC: any declared
 * user of the tenant may read/comment a scope of that tenant until
 * real auth + Work ABAC integration lands (see module report).
 */
@Component
public class CommentScopeValidator {

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final HistoryService historyService;
    private final CmmnHistoryService cmmnHistoryService;

    public CommentScopeValidator(TaskService taskService,
                                 CmmnTaskService cmmnTaskService,
                                 RuntimeService runtimeService,
                                 CmmnRuntimeService cmmnRuntimeService,
                                 HistoryService historyService,
                                 CmmnHistoryService cmmnHistoryService) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.historyService = historyService;
        this.cmmnHistoryService = cmmnHistoryService;
    }

    /** Throws COMMENT_SCOPE_NOT_FOUND unless the scope is in the tenant. */
    public void requireScope(String tenantId, String scopeType,
                             String scopeId) {
        String ownerTenant = switch (scopeType) {
            case CommentConstants.SCOPE_TASK -> taskTenant(scopeId);
            case CommentConstants.SCOPE_CASE -> caseTenant(scopeId);
            case CommentConstants.SCOPE_PROCESS -> processTenant(scopeId);
            default -> null;
        };
        if (ownerTenant == null
                || !tenantId.equals(effectiveTenant(ownerTenant))) {
            throw CommentException.scopeNotFound();
        }
    }

    private String taskTenant(String taskId) {
        var task = taskService.createTaskQuery().taskId(taskId)
                .singleResult();
        if (task != null) {
            return nullToBlank(task.getTenantId());
        }
        var cmmnTask = cmmnTaskService.createTaskQuery().taskId(taskId)
                .singleResult();
        if (cmmnTask != null) {
            return nullToBlank(cmmnTask.getTenantId());
        }
        var historic = historyService.createHistoricTaskInstanceQuery()
                .taskId(taskId).singleResult();
        if (historic != null) {
            return nullToBlank(historic.getTenantId());
        }
        var historicCmmn = cmmnHistoryService
                .createHistoricTaskInstanceQuery().taskId(taskId)
                .singleResult();
        return historicCmmn == null ? null
                : nullToBlank(historicCmmn.getTenantId());
    }

    private String caseTenant(String caseInstanceId) {
        var instance = cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseInstanceId).singleResult();
        if (instance != null) {
            return nullToBlank(instance.getTenantId());
        }
        var historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .caseInstanceId(caseInstanceId).singleResult();
        return historic == null ? null : nullToBlank(historic.getTenantId());
    }

    private String processTenant(String processInstanceId) {
        var instance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult();
        if (instance != null) {
            return nullToBlank(instance.getTenantId());
        }
        var historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult();
        return historic == null ? null : nullToBlank(historic.getTenantId());
    }

    private String effectiveTenant(String engineTenant) {
        return engineTenant == null || engineTenant.isBlank()
                ? CommentConstants.DEFAULT_TENANT : engineTenant;
    }

    private String nullToBlank(String tenantId) {
        return tenantId == null ? "" : tenantId;
    }
}
