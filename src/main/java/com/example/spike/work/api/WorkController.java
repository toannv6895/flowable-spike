package com.example.spike.work.api;

import java.util.Map;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.domain.FormDefaults;
import com.example.spike.serviceregistry.api.ApiHeaders;
import com.example.spike.work.application.SampleCaseService;
import com.example.spike.work.application.SampleProcessService;
import com.example.spike.work.application.WorkInstanceService;
import com.example.spike.work.application.WorkTaskService;
import com.example.spike.work.domain.ErrorCodes;
import com.example.spike.work.domain.WorkException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Work API (contract with the frontend):
 * <ul>
 *   <li>GET /api/work/tasks[?assignee=...][&amp;mine=true] -&gt;
 *       {items:[{taskId, name, assignee, candidateUsers, candidateGroups,
 *       createTime, dueDate, processInstanceId, formKey,
 *       sla:{state, completionDue, reactionDue, breached}|null}]},
 *       open tasks of the caller's tenant, oldest first; {@code mine=true}
 *       keeps only tasks assigned to the caller or whose candidate
 *       users/groups match the caller's identity</li>
 *   <li>POST /api/work/tasks/{taskId}/claim -&gt; the claimed task row;
 *       candidates-only when the task has candidates (403
 *       {@code taskNotCandidate}), anyone in the tenant when it has none,
 *       already assigned to someone else 409 {@code taskAlreadyClaimed},
 *       unknown/other-tenant 404 {@code taskNotFound}</li>
 *   <li>GET /api/work/process-instances -&gt; {items:[{id,
 *       processDefinitionKey, name, startTime}]}, running instances of the
 *       caller's tenant, oldest first</li>
 *   <li>GET /api/work/case-instances -&gt; {items:[{id, caseDefinitionKey,
 *       name, startTime}]}, same tenant semantics</li>
 *   <li>POST /api/work/sample-process/deploy -&gt; idempotent deploy of the
 *       seeded {@code loanApprovalSample} process for the caller's tenant
 *       (also deployed at startup for the default tenant)</li>
 *   <li>POST /api/work/sample-case/deploy -&gt; idempotent deploy of the
 *       seeded {@code loanCaseSample} case (also at startup)</li>
 *   <li>POST /api/work/sample-case/start -&gt; {caseInstanceId,
 *       caseDefinitionKey, name, tenantId}; deploys the sample case for the
 *       caller's tenant first when needed, then starts an instance</li>
 * </ul>
 * Identity headers stand in for OIDC, same as the other modules:
 * access-forms permission required, empty identity treated as system.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class WorkController {

    private final WorkTaskService taskService;
    private final WorkInstanceService instanceService;
    private final SampleProcessService sampleProcessService;
    private final SampleCaseService sampleCaseService;
    private final FormAccessControl accessControl;

    public WorkController(WorkTaskService taskService, WorkInstanceService instanceService,
                          SampleProcessService sampleProcessService,
                          SampleCaseService sampleCaseService,
                          FormAccessControl accessControl) {
        this.taskService = taskService;
        this.instanceService = instanceService;
        this.sampleProcessService = sampleProcessService;
        this.sampleCaseService = sampleCaseService;
        this.accessControl = accessControl;
    }

    @GetMapping(ApiPaths.TASKS)
    public Map<String, Object> tasks(
            @RequestParam(required = false) String assignee,
            @RequestParam(required = false, defaultValue = "false") boolean mine,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.tasks(identity.effectiveTenant(), assignee, mine,
                identity.userId(), identity.groups());
    }

    @PostMapping(ApiPaths.TASK_CLAIM)
    public Map<String, Object> claimTask(
            @PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.claim(identity.effectiveTenant(), identity.userId(),
                identity.groups(), taskId);
    }

    @GetMapping(ApiPaths.PROCESS_INSTANCES)
    public Map<String, Object> processInstances(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return instanceService.processInstances(identity.effectiveTenant(), identity.userId(), identity.groups());
    }

    @GetMapping(ApiPaths.CASE_INSTANCES)
    public Map<String, Object> caseInstances(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return instanceService.caseInstances(identity.effectiveTenant(), identity.userId(), identity.groups());
    }

    @GetMapping(ApiPaths.TASK_COMMENTS)
    public Map<String, Object> comments(
            @PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.comments(identity.effectiveTenant(),
                identity.userId(), identity.groups(), taskId);
    }

    @PostMapping(ApiPaths.TASK_COMMENTS)
    public Map<String, Object> addComment(
            @PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.addComment(identity.effectiveTenant(),
                identity.userId(), identity.groups(), taskId,
                body == null ? null : text(body.get("message")));
    }

    @GetMapping(ApiPaths.TASK_DOCUMENTS)
    public Map<String, Object> documents(
            @PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.documents(identity.effectiveTenant(),
                identity.userId(), identity.groups(), taskId);
    }

    @PostMapping(ApiPaths.TASK_DOCUMENTS)
    public Map<String, Object> addDocument(
            @PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        Map<String, Object> safe = body == null ? Map.of() : body;
        return taskService.addDocument(identity.effectiveTenant(),
                identity.userId(), identity.groups(), taskId,
                text(safe.get("name")), text(safe.get("description")),
                text(safe.get("url")), text(safe.get("contentBase64")),
                text(safe.get("contentType")));
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    @PostMapping(ApiPaths.SAMPLE_PROCESS_DEPLOY)
    public Map<String, Object> deploySampleProcess(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return sampleProcessService.deploySample(identity.effectiveTenant(), identity.userId());
    }

    @PostMapping(ApiPaths.SAMPLE_CASE_DEPLOY)
    public Map<String, Object> deploySampleCase(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return sampleCaseService.deploySample(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.SAMPLE_CASE_START)
    public Map<String, Object> startSampleCase(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return sampleCaseService.startSample(identity.effectiveTenant());
    }

    private FormAccessControl.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (!accessControl.hasAccessForms(identity)) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    "Permission " + FormDefaults.PERMISSION_ACCESS_FORMS + " is required");
        }
        return identity;
    }
}
