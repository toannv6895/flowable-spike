package com.example.spike.work.http;

import java.util.Map;

import com.example.spike.work.api.ApiPaths;
import com.example.spike.assignment.api.AssignmentTargets;
import com.example.spike.identity.api.IdentityDefaults;
import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.form.api.FormDefaults;
import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.work.application.SampleCaseService;
import com.example.spike.work.application.WorkCreationService;
import com.example.spike.work.application.SampleProcessService;
import com.example.spike.work.application.WorkInstanceService;
import com.example.spike.work.application.WorkTaskService;
import com.example.spike.work.api.ErrorCodes;
import com.example.spike.work.api.WorkException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * Work API (contract with the frontend):
 * <ul>
 *   <li>GET /api/work/tasks[?assignee=...][&amp;mine=true] -&gt;
 *       {items:[{taskId, name, assignee, candidateUsers, candidateGroups,
 *       createTime, dueDate, processInstanceId, formKey,
 *       sla:{state, status, definitionKey, definitionVersion,
 *       completionDue, reactionDue, dueAt, minutesRemaining, breached,
 *       timezone, suspendedAt, suspendedTotalSeconds}|null}]},
 *       open tasks of the caller's tenant, oldest first; {@code mine=true}
 *       keeps only tasks assigned to the caller or whose candidate
 *       users/groups match the caller's identity</li>
 *   <li>POST /api/work/tasks/{taskId}/claim -&gt; the claimed task row;
 *       candidates-only when the task has candidates (403
 *       {@code taskNotCandidate}), anyone in the tenant when it has none,
 *       already assigned to someone else 409 {@code taskAlreadyClaimed},
 *       unknown/other-tenant 404 {@code taskNotFound}</li>
 *   <li>GET /api/work/process-instances -&gt; {items:[{id,
 *       processDefinitionKey, name, startTime, sla}]}, running instances of
 *       the caller's tenant, oldest first; {@code sla} is the process-scope
 *       SLA indicator summary (same shape as the task row) or null</li>
 *   <li>GET /api/work/case-instances -&gt; {items:[{id, caseDefinitionKey,
 *       name, startTime, sla}]}, same tenant semantics; {@code sla} is the
 *       case-scope SLA indicator summary or null</li>
 *   <li>GET /api/work/definitions -&gt; {items:[{kind, key, name, version,
 *       hasStartForm}]}, latest deployed process/case definitions of the
 *       caller's tenant (Work Create New catalog)</li>
 *   <li>POST /api/work/definitions/{kind}/{key}/start {variables} -&gt;
 *       {kind, definitionKey, name, instanceId, processInstanceId|
 *       caseInstanceId}; starts a real instance (authored definitions go
 *       through the modeling runtime: policy/sequence/initiator),
 *       unknown/other-tenant key 404</li>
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
 * a user identity and the access-forms permission are required;
 * no identity is 401, never a system bypass.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class WorkController {

    private final WorkTaskService taskService;
    private final WorkInstanceService instanceService;
    private final SampleProcessService sampleProcessService;
    private final SampleCaseService sampleCaseService;
    private final WorkCreationService creationService;
    private final HeaderAccessService accessControl;
    private final AssignmentTargets assignmentTargets;

    /** oidc = danh tính do BFF tiêm từ phiên IdP đã xác thực. */
    @org.springframework.beans.factory.annotation.Value(
            "${spike.identity.mode:dev-header}")
    private String identityMode;

    public WorkController(WorkTaskService taskService, WorkInstanceService instanceService,
                          SampleProcessService sampleProcessService,
                          SampleCaseService sampleCaseService,
                          WorkCreationService creationService,
                          HeaderAccessService accessControl,
                          AssignmentTargets assignmentTargets) {
        this.taskService = taskService;
        this.instanceService = instanceService;
        this.sampleProcessService = sampleProcessService;
        this.sampleCaseService = sampleCaseService;
        this.creationService = creationService;
        this.accessControl = accessControl;
        this.assignmentTargets = assignmentTargets;
    }

    @GetMapping(ApiPaths.TASKS)
    public Map<String, Object> tasks(
            @RequestParam(required = false) String assignee,
            @RequestParam(required = false, defaultValue = "false") boolean mine,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false, defaultValue = "0") int start,
            @RequestParam(required = false, defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String sla,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.tasks(identity.effectiveTenant(), assignee,
                filter != null ? filter : (mine ? "mine" : "open"),
                identity.userId(), identity.groups(),
                start, Math.min(Math.max(size, 1), 100), q, sort, sla);
    }

    /** T8 ad-hoc (standalone) task creation. */
    @PostMapping(ApiPaths.TASKS)
    public Map<String, Object> createTask(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.createAdHocTask(identity.effectiveTenant(),
                identity.userId(), identity.groups(),
                body == null ? Map.of() : body);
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

    /**
     * Get Next Work: highest-urgency claimable task for the caller
     * (see WorkTaskService.getNextWork). Body optional:
     * {minUrgency 0..100, queue candidate-group, claim default true;
     * claim=false peeks without taking the task}.
     */
    @PostMapping(ApiPaths.NEXT_WORK)
    public Map<String, Object> nextWork(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        Map<String, Object> request = body == null ? Map.of() : body;
        // Strict typing (QA2-13): a string "false" must never claim,
        // a numeric queue must never be silently ignored, and a
        // fractional minUrgency must never truncate.
        Integer minUrgency = null;
        Object minUrgencyValue = request.get("minUrgency");
        if (minUrgencyValue != null) {
            if (!(minUrgencyValue instanceof Number n)
                    || n.doubleValue() != Math.floor(n.doubleValue())) {
                throw new WorkException(ErrorCodes.TASK_FILTER_INVALID,
                        400, "minUrgency must be a number 0..100");
            }
            minUrgency = n.intValue();
        }
        Object queueValue = request.get("queue");
        if (queueValue != null && !(queueValue instanceof String)) {
            throw new WorkException(ErrorCodes.TASK_FILTER_INVALID, 422,
                    "queue must be a string");
        }
        String queue = (String) queueValue;
        Object claimValue = request.get("claim");
        if (claimValue != null && !(claimValue instanceof Boolean)) {
            throw new WorkException(ErrorCodes.TASK_FILTER_INVALID, 422,
                    "claim must be a boolean");
        }
        boolean claim = claimValue == null || (Boolean) claimValue;
        return taskService.getNextWork(identity.effectiveTenant(),
                identity.userId(), identity.groups(), minUrgency, queue,
                claim);
    }

    @GetMapping(ApiPaths.PROCESS_INSTANCES)
    public Map<String, Object> processInstances(
            @RequestParam(required = false, defaultValue = "0") int start,
            @RequestParam(required = false, defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false) String definitionKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return instanceService.processInstances(identity.effectiveTenant(),
                identity.userId(), identity.groups(),
                start, Math.min(Math.max(size, 1), 100), q, filter,
                definitionKey);
    }

    @GetMapping(ApiPaths.CASE_INSTANCES)
    public Map<String, Object> caseInstances(
            @RequestParam(required = false, defaultValue = "0") int start,
            @RequestParam(required = false, defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String filter,
            @RequestParam(required = false) String definitionKey,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return instanceService.caseInstances(identity.effectiveTenant(),
                identity.userId(), identity.groups(),
                start, Math.min(Math.max(size, 1), 100), q, filter,
                definitionKey);
    }


    /** Unified Work inbox: cases + processes, true total, server
     *  search/filter/sort/SLA before paging. */
    @GetMapping(ApiPaths.INSTANCES)
    public Map<String, Object> instances(
            @RequestParam(required = false, defaultValue = "0") int start,
            @RequestParam(required = false, defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String sla,
            @RequestParam(required = false) String filter,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return instanceService.instances(identity.effectiveTenant(),
                identity.userId(), identity.groups(),
                start, Math.min(Math.max(size, 1), 100), q, sort, sla,
                filter);
    }

    @GetMapping(ApiPaths.TASK_DETAIL)
    public Map<String, Object> taskDetail(@PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.detail(identity.effectiveTenant(), identity.userId(),
                identity.groups(), taskId);
    }

    @PostMapping(ApiPaths.TASK_ACTIONS)
    public Map<String, Object> taskAction(@PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.action(identity.effectiveTenant(), identity.userId(),
                identity.groups(), taskId, body);
    }

    @PostMapping(ApiPaths.TASK_SUBTASKS)
    public Map<String, Object> createSubtask(@PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.createSubtask(identity.effectiveTenant(), identity.userId(),
                identity.groups(), taskId, body == null ? Map.of() : body);
    }

    @PostMapping(ApiPaths.TASK_WATCHERS)
    public Map<String, Object> watcher(@PathVariable String taskId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.watcher(identity.effectiveTenant(), identity.userId(),
                identity.groups(), taskId, body == null ? Map.of() : body);
    }

    @GetMapping(ApiPaths.TASK_DOCUMENT_CONTENT)
    public ResponseEntity<byte[]> documentContent(@PathVariable String taskId,
            @PathVariable String documentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(taskService.documentContent(identity.effectiveTenant(),
                        identity.userId(), identity.groups(), taskId, documentId));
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

    @PutMapping(ApiPaths.TASK_COMMENT)
    public Map<String, Object> editComment(
            @PathVariable String taskId,
            @PathVariable String commentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.editComment(identity.effectiveTenant(),
                identity.userId(), identity.groups(), taskId, commentId,
                body == null ? null : text(body.get("message")));
    }

    @DeleteMapping(ApiPaths.TASK_COMMENT)
    public Map<String, Object> deleteComment(
            @PathVariable String taskId,
            @PathVariable String commentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return taskService.deleteComment(identity.effectiveTenant(),
                identity.userId(), identity.groups(), taskId, commentId);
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

    @GetMapping(ApiPaths.DEFINITIONS)
    public Map<String, Object> definitions(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireAccess(user, tenant, groups);
        return creationService.definitions(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.DEFINITION_START)
    public Map<String, Object> startDefinition(
            @PathVariable String kind,
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) Map<String, Object> body) {
        var identity = requireAccess(user, tenant, groups);
        Map<String, Object> variables = body != null
                && body.get("variables") instanceof Map<?, ?> map
                ? castVariables(map) : Map.of();
        // Top-level businessKey is part of the start contract
        // (W2-GEN-2); variables.businessKey is the other spelling.
        Object businessKey = body == null ? null
                : body.get("businessKey");
        if (businessKey != null && !(businessKey instanceof String)) {
            throw new com.example.spike.work.api.WorkException(
                    com.example.spike.work.api.ErrorCodes.TASK_INVALID,
                    400, "businessKey must be a text value");
        }
        return creationService.start(identity.effectiveTenant(),
                identity.userId(), identity.groups(), kind, key, variables,
                (String) businessKey);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castVariables(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    @PostMapping(ApiPaths.SAMPLE_PROCESS_DEPLOY)
    public Map<String, Object> deploySampleProcess(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireSampleEnabled();
        var identity = requireAccess(user, tenant, groups);
        return sampleProcessService.deploySample(identity.effectiveTenant(), identity.userId());
    }

    @PostMapping(ApiPaths.SAMPLE_CASE_DEPLOY)
    public Map<String, Object> deploySampleCase(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireSampleEnabled();
        var identity = requireAccess(user, tenant, groups);
        return sampleCaseService.deploySample(identity.effectiveTenant());
    }

    @PostMapping(ApiPaths.SAMPLE_CASE_START)
    public Map<String, Object> startSampleCase(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        requireSampleEnabled();
        var identity = requireAccess(user, tenant, groups);
        return sampleCaseService.startSample(identity.effectiveTenant(),
                identity.userId());
    }

    /**
     * Sample endpoints exist only when the sample gate is on (dev by
     * default, design §3.5); when off they answer 404 NOT_FOUND as if
     * the route did not exist, before any identity check.
     */
    private void requireSampleEnabled() {
        if (!sampleProcessService.sampleEnabled()
                || !sampleCaseService.sampleEnabled()) {
            throw new WorkException("NOT_FOUND", 404, "Not found");
        }
    }

    private HeaderAccessService.Identity requireAccess(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (identity.userId() == null || identity.userId().isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 401,
                    "A user identity is required");
        }
        if (!accessControl.hasAccessForms(identity)) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    FormDefaults.FORBIDDEN_MESSAGE);
        }
        // The caller must belong to the tenant directory, same rule
        // assignee/watcher validation already applies: when the
        // tenant has directory users, an unknown caller id is not
        // let in just for presenting the access-forms group.
        // Tenants without a directory (identity stand-in) keep
        // working. A seed id belongs to exactly one seed tenant:
        // presenting it to a different seed tenant is refused on
        // every verb (wave1 adv-1) instead of the old any-seed
        // bypass. Non-seed callers must be in the tenant directory
        // when the tenant has one.
        String tenantId = identity.effectiveTenant();
        var seedUser = IdentityDefaults.SEED_USERS.stream()
                .filter(seed -> identity.userId().equals(seed.id()))
                .findFirst();
        boolean seedTenant = IdentityDefaults.SEED_USERS.stream()
                .anyMatch(seed -> tenantId.equals(seed.tenantId()));
        if (seedUser.isPresent() && seedTenant
                && !tenantId.equals(seedUser.get().tenantId())) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    "This user is not a member of the workspace");
        }
        if (seedUser.isEmpty() && !"oidc".equals(identityMode)) {
            // Dev-header: header tự khai nên phải thuộc danh bạ
            // tenant. OIDC: BFF đã xác thực với IdP và tiêm
            // user/group từ phiên, danh bạ đồng bộ chậm không
            // được chặn người dùng hợp lệ (kể cả admin) khỏi Work.
            var directory = assignmentTargets.options(tenantId, "user", null);
            if (!directory.isEmpty() && directory.stream()
                    .noneMatch(option -> identity.userId().equals(option.key()))) {
                throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                        "This user is not a member of the workspace");
            }
        }
        return identity;
    }
}
