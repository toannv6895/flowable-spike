package com.example.spike.content.application;

import java.util.Set;

import com.example.spike.content.api.ContentConstants;
import com.example.spike.content.api.ContentScopeService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;

/**
 * Resolves engine scopes (case/process/task) for content folders:
 * existence + tenant + display name, and whether a caller is "related"
 * to the scope (task assignee/owner/candidate, case/process start user).
 * Historic instances count as existing so documents of a completed
 * case/process/task stay reachable. Blank engine tenant reads as the
 * default tenant, matching the Work/Form modules.
 */
@Component
public class ScopeResolver implements ContentScopeService {

    public record ScopeInfo(String scopeType, String scopeId, String name,
                            String processInstanceId, String taskId) {
    }

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final HistoryService historyService;
    private final CmmnHistoryService cmmnHistoryService;
    private final RepositoryService repositoryService;
    private final CmmnRepositoryService cmmnRepositoryService;

    public ScopeResolver(TaskService taskService, CmmnTaskService cmmnTaskService,
                         RuntimeService runtimeService,
                         CmmnRuntimeService cmmnRuntimeService,
                         HistoryService historyService,
                         CmmnHistoryService cmmnHistoryService,
                         RepositoryService repositoryService,
                         CmmnRepositoryService cmmnRepositoryService) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.historyService = historyService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.repositoryService = repositoryService;
        this.cmmnRepositoryService = cmmnRepositoryService;
    }

    /** Null when the scope does not exist in this tenant. */
    public ScopeInfo resolve(String tenant, String scopeType, String scopeId) {
        if (scopeId == null || scopeId.isBlank()) {
            return null;
        }
        try {
            return switch (scopeType) {
                case ContentConstants.SCOPE_TASK -> resolveTask(tenant, scopeId);
                case ContentConstants.SCOPE_CMMN -> resolveCase(tenant, scopeId);
                case ContentConstants.SCOPE_BPMN -> resolveProcess(tenant, scopeId);
                default -> null;
            };
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public boolean isRelated(String tenant, String scopeType, String scopeId,
                             String userId, Set<String> groups) {
        if (userId == null || scopeType == null || scopeId == null) {
            return false;
        }
        try {
            return switch (scopeType) {
                case ContentConstants.SCOPE_TASK ->
                        taskRelated(scopeId, userId, groups);
                case ContentConstants.SCOPE_CMMN ->
                        userId.equals(caseStartUser(scopeId));
                case ContentConstants.SCOPE_BPMN ->
                        userId.equals(processStartUser(scopeId));
                default -> false;
            };
        } catch (RuntimeException e) {
            return false;
        }
    }

    private ScopeInfo resolveTask(String tenant, String taskId) {
        Task task = findTask(taskId);
        if (task != null) {
            if (!tenant.equals(effectiveTenant(task.getTenantId()))) {
                return null;
            }
            return new ScopeInfo(ContentConstants.SCOPE_TASK, taskId,
                    nameOr(task.getName(), "Task"),
                    task.getProcessInstanceId(), taskId);
        }
        var historic = historyService.createHistoricTaskInstanceQuery()
                .taskId(taskId).singleResult();
        if (historic == null
                || !tenant.equals(effectiveTenant(historic.getTenantId()))) {
            return null;
        }
        return new ScopeInfo(ContentConstants.SCOPE_TASK, taskId,
                nameOr(historic.getName(), "Task"),
                historic.getProcessInstanceId(), taskId);
    }

    private ScopeInfo resolveCase(String tenant, String caseId) {
        var instance = cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseId).singleResult();
        if (instance != null) {
            if (!tenant.equals(effectiveTenant(instance.getTenantId()))) {
                return null;
            }
            String name = instance.getName();
            if (name == null || name.isBlank()) {
                name = caseDefinitionName(instance.getCaseDefinitionId());
            }
            return new ScopeInfo(ContentConstants.SCOPE_CMMN, caseId,
                    nameOr(name, "Case"), null, null);
        }
        var historic = cmmnHistoryService.createHistoricCaseInstanceQuery()
                .caseInstanceId(caseId).singleResult();
        if (historic == null
                || !tenant.equals(effectiveTenant(historic.getTenantId()))) {
            return null;
        }
        String name = historic.getName();
        if (name == null || name.isBlank()) {
            name = caseDefinitionName(historic.getCaseDefinitionId());
        }
        return new ScopeInfo(ContentConstants.SCOPE_CMMN, caseId,
                nameOr(name, "Case"), null, null);
    }

    private ScopeInfo resolveProcess(String tenant, String processId) {
        var instance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processId).singleResult();
        if (instance != null) {
            if (!tenant.equals(effectiveTenant(instance.getTenantId()))) {
                return null;
            }
            String name = instance.getName();
            if (name == null || name.isBlank()) {
                name = processDefinitionName(instance.getProcessDefinitionId());
            }
            return new ScopeInfo(ContentConstants.SCOPE_BPMN, processId,
                    nameOr(name, "Process"), processId, null);
        }
        var historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(processId).singleResult();
        if (historic == null
                || !tenant.equals(effectiveTenant(historic.getTenantId()))) {
            return null;
        }
        String name = historic.getName();
        if (name == null || name.isBlank()) {
            name = processDefinitionName(historic.getProcessDefinitionId());
        }
        return new ScopeInfo(ContentConstants.SCOPE_BPMN, processId,
                nameOr(name, "Process"), processId, null);
    }

    private boolean taskRelated(String taskId, String userId, Set<String> groups) {
        Task task = findTask(taskId);
        if (task != null) {
            if (userId.equals(task.getAssignee()) || userId.equals(task.getOwner())) {
                return true;
            }
            boolean cmmn = task.getScopeDefinitionId() != null
                    && task.getProcessDefinitionId() == null;
            var links = cmmn ? cmmnTaskService.getIdentityLinksForTask(taskId)
                    : taskService.getIdentityLinksForTask(taskId);
            for (var link : links) {
                if (!IdentityLinkType.CANDIDATE.equals(link.getType())) {
                    continue;
                }
                if (userId.equals(link.getUserId())) {
                    return true;
                }
                if (link.getGroupId() != null && groups != null
                        && groups.contains(link.getGroupId())) {
                    return true;
                }
            }
            return false;
        }
        var historic = historyService.createHistoricTaskInstanceQuery()
                .taskId(taskId).singleResult();
        return historic != null && (userId.equals(historic.getAssignee())
                || userId.equals(historic.getOwner()));
    }

    private String caseStartUser(String caseId) {
        var instance = cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseId).singleResult();
        if (instance != null) {
            return instance.getStartUserId();
        }
        var historic = cmmnHistoryService.createHistoricCaseInstanceQuery()
                .caseInstanceId(caseId).singleResult();
        return historic == null ? null : historic.getStartUserId();
    }

    private String processStartUser(String processId) {
        var instance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processId).singleResult();
        if (instance != null) {
            return instance.getStartUserId();
        }
        var historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(processId).singleResult();
        return historic == null ? null : historic.getStartUserId();
    }

    private Task findTask(String taskId) {
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(taskId).singleResult();
        }
        return task;
    }

    private String caseDefinitionName(String definitionId) {
        if (definitionId == null) {
            return null;
        }
        var definition = cmmnRepositoryService.createCaseDefinitionQuery()
                .caseDefinitionId(definitionId).singleResult();
        return definition == null ? null : definition.getName();
    }

    private String processDefinitionName(String definitionId) {
        if (definitionId == null) {
            return null;
        }
        var definition = repositoryService.createProcessDefinitionQuery()
                .processDefinitionId(definitionId).singleResult();
        return definition == null ? null : definition.getName();
    }

    private String nameOr(String name, String fallback) {
        return name == null || name.isBlank() ? fallback : name;
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? ContentConstants.DEFAULT_TENANT : tenantId;
    }
}
