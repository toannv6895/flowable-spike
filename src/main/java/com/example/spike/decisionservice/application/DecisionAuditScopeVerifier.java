package com.example.spike.decisionservice.application;

import com.example.spike.decisionservice.domain.DecisionServiceConstants;
import com.example.spike.decisionservice.domain.DecisionServiceException;
import com.example.spike.modeling.domain.ModelingDefaults;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;

/**
 * Verifies caller-supplied audit scope (process/case/task) before a
 * decisionService evaluate records it: every supplied id must exist
 * (runtime or historic) in the caller's tenant, and a task must
 * belong to the supplied process/case. Without this, a forms-only
 * caller could forge audit rows scoped to arbitrary instances.
 */
@Component
public class DecisionAuditScopeVerifier {

    private final RuntimeService runtimeService;
    private final HistoryService historyService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnHistoryService cmmnHistoryService;
    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;

    public DecisionAuditScopeVerifier(RuntimeService runtimeService,
                                      HistoryService historyService,
                                      CmmnRuntimeService cmmnRuntimeService,
                                      CmmnHistoryService cmmnHistoryService,
                                      TaskService taskService,
                                      CmmnTaskService cmmnTaskService) {
        this.runtimeService = runtimeService;
        this.historyService = historyService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
    }

    public void verify(String tenant, String processInstanceId,
                       String caseInstanceId, String taskId) {
        if (processInstanceId != null
                && !processExists(tenant, processInstanceId)) {
            throw unknown("process instance", processInstanceId);
        }
        if (caseInstanceId != null
                && !caseExists(tenant, caseInstanceId)) {
            throw unknown("case instance", caseInstanceId);
        }
        if (taskId != null) {
            verifyTask(tenant, processInstanceId, caseInstanceId, taskId);
        }
    }

    private boolean processExists(String tenant, String id) {
        var instance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(id).singleResult();
        if (instance != null) {
            return tenantMatches(tenant, instance.getTenantId());
        }
        var historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(id).singleResult();
        return historic != null
                && tenantMatches(tenant, historic.getTenantId());
    }

    private boolean caseExists(String tenant, String id) {
        var instance = cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(id).singleResult();
        if (instance != null) {
            return tenantMatches(tenant, instance.getTenantId());
        }
        var historic = cmmnHistoryService.createHistoricCaseInstanceQuery()
                .caseInstanceId(id).singleResult();
        return historic != null
                && tenantMatches(tenant, historic.getTenantId());
    }

    private void verifyTask(String tenant, String processInstanceId,
                            String caseInstanceId, String taskId) {
        Task task = taskService.createTaskQuery().taskId(taskId)
                .singleResult();
        boolean cmmn = false;
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(taskId)
                    .singleResult();
            cmmn = task != null;
        }
        if (task != null) {
            if (!tenantMatches(tenant, task.getTenantId())) {
                throw unknown("task", taskId);
            }
            if (processInstanceId != null && !processInstanceId.equals(
                    task.getProcessInstanceId())) {
                throw unknown("task", taskId);
            }
            if (caseInstanceId != null && !(cmmn
                    && caseInstanceId.equals(task.getScopeId()))) {
                throw unknown("task", taskId);
            }
            return;
        }
        var historic = historyService.createHistoricTaskInstanceQuery()
                .taskId(taskId).singleResult();
        if (historic == null
                || !tenantMatches(tenant, historic.getTenantId())
                || (processInstanceId != null && !processInstanceId.equals(
                        historic.getProcessInstanceId()))) {
            throw unknown("task", taskId);
        }
    }

    private boolean tenantMatches(String tenant, String engineTenant) {
        String effective = engineTenant == null || engineTenant.isBlank()
                ? ModelingDefaults.DEFAULT_TENANT : engineTenant;
        String caller = tenant == null || tenant.isBlank()
                ? ModelingDefaults.DEFAULT_TENANT : tenant;
        return caller.equals(effective);
    }

    private DecisionServiceException unknown(String kind, String id) {
        return new DecisionServiceException(
                DecisionServiceConstants.ERR_INVALID, 422,
                "The " + kind + " '" + id
                        + "' does not exist in this tenant; the audit "
                        + "scope was not recorded");
    }
}
