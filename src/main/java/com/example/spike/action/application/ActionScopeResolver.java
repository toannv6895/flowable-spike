package com.example.spike.action.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.example.spike.action.domain.ActionConstants;
import com.example.spike.action.domain.ActionException;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;

/**
 * Resolves an action scope instance (case/process/task) in the
 * caller's tenant for availability filtering and bot execution:
 * definition key, state and the caller's identity-link types on the
 * instance. Another tenant's instance reads as 404.
 */
@Component
public class ActionScopeResolver {

    public record ScopeInfo(String scopeType, String scopeId,
                            String definitionKey, String state,
                            Set<String> identityLinkTypes) {
    }

    private final CmmnRuntimeService cmmnRuntimeService;
    private final RuntimeService runtimeService;
    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;

    public ActionScopeResolver(CmmnRuntimeService cmmnRuntimeService,
                               RuntimeService runtimeService,
                               TaskService taskService,
                               CmmnTaskService cmmnTaskService) {
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.runtimeService = runtimeService;
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
    }

    /** Null when no scopeId is given (menu without an instance). */
    public ScopeInfo resolve(String tenant, String scopeType,
                             String scopeId, String userId,
                             Set<String> groups) {
        if (scopeId == null || scopeId.isBlank()) {
            return null;
        }
        String type = scopeType == null || scopeType.isBlank()
                ? ActionConstants.SCOPE_CMMN : scopeType.trim();
        return switch (type) {
            case ActionConstants.SCOPE_CMMN ->
                    caseScope(tenant, scopeId, userId, groups);
            case ActionConstants.SCOPE_BPMN ->
                    processScope(tenant, scopeId, userId, groups);
            case ActionConstants.SCOPE_TASK ->
                    taskScope(tenant, scopeId, userId, groups);
            default -> throw ActionException.invalid(
                    "scopeType must be one of " + ActionConstants.SCOPES);
        };
    }

    private ScopeInfo caseScope(String tenant, String scopeId,
                                String userId, Set<String> groups) {
        CaseInstance instance = cmmnRuntimeService
                .createCaseInstanceQuery().caseInstanceId(scopeId)
                .singleResult();
        if (instance == null
                || !tenant.equals(effectiveTenant(instance.getTenantId()))) {
            throw scopeNotFound(scopeId);
        }
        List<IdentityLink> links = safeLinks(() -> cmmnRuntimeService
                .getIdentityLinksForCaseInstance(scopeId));
        return new ScopeInfo(ActionConstants.SCOPE_CMMN, scopeId,
                instance.getCaseDefinitionKey(), instance.getState(),
                linkTypes(links, userId, groups));
    }

    private ScopeInfo processScope(String tenant, String scopeId,
                                   String userId, Set<String> groups) {
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery().processInstanceId(scopeId)
                .singleResult();
        if (instance == null
                || !tenant.equals(effectiveTenant(instance.getTenantId()))) {
            throw scopeNotFound(scopeId);
        }
        List<IdentityLink> links = safeLinks(() -> runtimeService
                .getIdentityLinksForProcessInstance(scopeId));
        return new ScopeInfo(ActionConstants.SCOPE_BPMN, scopeId,
                instance.getProcessDefinitionKey(),
                instance.isSuspended() ? "SUSPENDED" : "ACTIVE",
                linkTypes(links, userId, groups));
    }

    private ScopeInfo taskScope(String tenant, String scopeId,
                                String userId, Set<String> groups) {
        Task task = taskService.createTaskQuery().taskId(scopeId)
                .singleResult();
        boolean cmmn = false;
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(scopeId)
                    .singleResult();
            cmmn = task != null;
        }
        if (task == null
                || !tenant.equals(effectiveTenant(task.getTenantId()))) {
            throw scopeNotFound(scopeId);
        }
        boolean cmmnTask = cmmn;
        List<IdentityLink> links = safeLinks(() -> cmmnTask
                ? cmmnTaskService.getIdentityLinksForTask(scopeId)
                : taskService.getIdentityLinksForTask(scopeId));
        Set<String> types = linkTypes(links, userId, groups);
        if (userId != null && userId.equals(task.getAssignee())) {
            types.add("assignee");
        }
        if (userId != null && userId.equals(task.getOwner())) {
            types.add("owner");
        }
        return new ScopeInfo(ActionConstants.SCOPE_TASK, scopeId,
                task.getTaskDefinitionKey(),
                task.isSuspended() ? "SUSPENDED" : "ACTIVE", types);
    }

    private Set<String> linkTypes(List<IdentityLink> links, String userId,
                                  Set<String> groups) {
        Set<String> types = new LinkedHashSet<>();
        for (IdentityLink link : links) {
            boolean mine = userId != null
                    && userId.equals(link.getUserId())
                    || link.getGroupId() != null && groups != null
                            && groups.contains(link.getGroupId());
            if (mine && link.getType() != null) {
                types.add(link.getType());
            }
        }
        return types;
    }

    private List<IdentityLink> safeLinks(
            java.util.function.Supplier<List<IdentityLink>> supplier) {
        try {
            List<IdentityLink> links = supplier.get();
            return links == null ? List.of() : links;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private ActionException scopeNotFound(String scopeId) {
        return new ActionException(ActionConstants.ERR_NOT_FOUND, 404,
                "Scope instance " + scopeId + " not found");
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? ActionConstants.DEFAULT_TENANT : tenantId;
    }
}
