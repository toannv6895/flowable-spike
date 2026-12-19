package com.example.spike.history.api;

import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.history.application.WorkHistoryService;
import com.example.spike.history.domain.HistoryException;
import com.example.spike.serviceregistry.api.ApiHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Work history tab + decisions tab (batch D), same Work gate as
 * {@code WorkController} (access-forms; empty identity = system):
 * <ul>
 *   <li>GET /api/work/process-instances/{id}/history/activities
 *       ?start=&amp;size= -&gt; {items:[{activityId, activityName,
 *       activityType, assignee, completedBy, startTime, endTime,
 *       durationInMillis, taskId, ...}], total, start, size}</li>
 *   <li>GET /api/work/case-instances/{id}/history/plan-items -&gt;
 *       {items:[{elementId, name, planItemDefinitionType, state,
 *       assignee, createTime, lastStartedTime, completedTime,
 *       endedTime, durationInMillis, ...}], total, start, size}</li>
 *   <li>GET .../history/variables (process + case) -&gt; historic
 *       variables, secret-looking keys masked</li>
 *   <li>GET /api/work/decisions?processInstanceId=&amp;caseInstanceId=
 *       &amp;decisionKey=&amp;start=&amp;size= -&gt; historic decision
 *       executions (own decision_audit + engine native rows),
 *       newest first; GET /api/work/decisions/{id} -&gt; one row
 *       with inputs/outputs/results (engine rows carry auditData)</li>
 * </ul>
 * Another tenant's instance reads as 404.
 */
@RestController
public class WorkHistoryController {

    private final WorkHistoryService history;
    private final FormAccessControl accessControl;

    public WorkHistoryController(WorkHistoryService history,
                                 FormAccessControl accessControl) {
        this.history = history;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.PROCESS_ACTIVITIES)
    public Map<String, Object> processActivities(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int start,
            @RequestParam(defaultValue = "50") int size,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAccess(user, tenant, groups);
        return history.processActivities(identity.effectiveTenant(),
                identity.userId(), identity.groups(), id, start, size);
    }

    @GetMapping(ApiPaths.PROCESS_VARIABLES)
    public Map<String, Object> processVariables(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int start,
            @RequestParam(defaultValue = "50") int size,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAccess(user, tenant, groups);
        return history.processVariables(identity.effectiveTenant(),
                identity.userId(), identity.groups(), id, start, size);
    }

    @GetMapping(ApiPaths.CASE_PLAN_ITEMS)
    public Map<String, Object> casePlanItems(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int start,
            @RequestParam(defaultValue = "50") int size,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAccess(user, tenant, groups);
        return history.casePlanItems(identity.effectiveTenant(),
                identity.userId(), identity.groups(), id, start, size);
    }

    @GetMapping(ApiPaths.CASE_VARIABLES)
    public Map<String, Object> caseVariables(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int start,
            @RequestParam(defaultValue = "50") int size,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAccess(user, tenant, groups);
        return history.caseVariables(identity.effectiveTenant(),
                identity.userId(), identity.groups(), id, start, size);
    }

    @GetMapping(ApiPaths.DECISIONS)
    public Map<String, Object> decisions(
            @RequestParam(required = false) String processInstanceId,
            @RequestParam(required = false) String caseInstanceId,
            @RequestParam(required = false) String decisionKey,
            @RequestParam(defaultValue = "0") int start,
            @RequestParam(defaultValue = "50") int size,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAccess(user, tenant, groups);
        return history.decisions(identity.effectiveTenant(),
                identity.userId(), identity.groups(), processInstanceId,
                caseInstanceId, decisionKey, start, size);
    }

    @GetMapping(ApiPaths.DECISION)
    public Map<String, Object> decision(
            @PathVariable String id,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = requireAccess(user, tenant, groups);
        return history.decision(identity.effectiveTenant(), id);
    }

    private FormAccessControl.Identity requireAccess(String user,
                                                     String tenant,
                                                     String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!accessControl.hasAccessForms(identity)) {
            throw HistoryException.forbidden("Permission "
                    + FormDefaults.PERMISSION_ACCESS_FORMS
                    + " is required");
        }
        return identity;
    }
}
