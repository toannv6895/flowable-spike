package com.example.spike.work.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.assignment.application.AssignmentTargetService;
import com.example.spike.content.application.ContentService;
import com.example.spike.content.application.LegacyContentMigrationService;
import com.example.spike.content.domain.ContentCaller;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.domain.ContentException;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.security.abac.AbacResourceService;
import com.example.spike.form.application.FormTaskService;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.search.application.SearchIndexingService;
import com.example.spike.search.domain.SearchConstants;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.work.domain.ErrorCodes;
import com.example.spike.work.domain.ProblemIds;
import com.example.spike.work.domain.WorkDefaults;
import com.example.spike.work.domain.WorkException;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Work inbox: open BPMN + CMMN tasks of the caller's tenant (blank Flowable
 * tenant reads as the default tenant, matching the Form module), oldest
 * first. Each row carries the attached form key (form:reference or
 * flowable:formKey, null when none), the candidate users/groups from the
 * task identity links, and the task-scope SLA instance summary
 * ({state, completionDue, reactionDue, breached}) or null when the task has
 * no SLA. {@code breached} is true when the SLA recorded a breach or an
 * ACTIVE instance is already past its completion due date.
 *
 * <p>{@code mine=true} narrows the inbox to the caller's identity (the
 * X-User/X-Groups header stand-in, same identity the Form API uses): tasks
 * assigned to the user, plus tasks whose candidate users contain the user
 * or whose candidate groups intersect the user's groups. Without a user
 * identity {@code mine} matches nothing.
 *
 * <p>Claim rules (decided): a task with candidates may only be claimed by a
 * candidate user or a member of a candidate group (403
 * {@code taskNotCandidate} otherwise); a task with no candidates at all may
 * be claimed by anyone in the tenant. A task already assigned to someone
 * else is 409 {@code taskAlreadyClaimed}; re-claiming your own task is an
 * idempotent success. Unknown tasks and other tenants' tasks are 404
 * {@code taskNotFound}, like the rest of the tenant isolation.
 */
@Service
public class WorkTaskService {

    private record Candidates(List<String> users, List<String> groups) {
        boolean isEmpty() {
            return users.isEmpty() && groups.isEmpty();
        }

        boolean contains(String userId, Set<String> userGroups) {
            return userId != null && users.contains(userId)
                    || userGroups != null && groups.stream().anyMatch(userGroups::contains);
        }
    }

    private record ResolvedTask(Task task, boolean cmmn, Candidates candidates) {
    }

    private final TaskService taskService;
    private final CmmnTaskService cmmnTaskService;
    private final FormTaskService formTaskService;
    private final SlaInstanceRepository slaInstanceRepository;
    private final CanonicalMembershipService membership;
    private final AssignmentTargetService assignmentTargets;
    private final SecurityPolicyService securityPolicies;
    private final AbacResourceService abacResources;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final ContentService contentService;
    private final LegacyContentMigrationService migrationService;
    private final SearchIndexingService searchIndexing;

    public WorkTaskService(TaskService taskService, CmmnTaskService cmmnTaskService,
                           FormTaskService formTaskService,
                           SlaInstanceRepository slaInstanceRepository,
                           CanonicalMembershipService membership,
                           AssignmentTargetService assignmentTargets,
                           SecurityPolicyService securityPolicies,
                           AbacResourceService abacResources,
                           RuntimeService runtimeService,
                           CmmnRuntimeService cmmnRuntimeService,
                           ContentService contentService,
                           LegacyContentMigrationService migrationService,
                           SearchIndexingService searchIndexing) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.formTaskService = formTaskService;
        this.slaInstanceRepository = slaInstanceRepository;
        this.membership = membership;
        this.assignmentTargets = assignmentTargets;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.contentService = contentService;
        this.migrationService = migrationService;
        this.searchIndexing = searchIndexing;
    }

    /** ABAC resource + policy keys for a task (empty keys = unrestricted). */
    private com.example.spike.security.abac.AbacModels.ResourceContext
            resource(String tenant, Task task) {
        boolean cmmn = task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null;
        return abacResources.forTask(tenant, task, cmmn);
    }

    /**
     * Session/token groups union canonical membership read-model and the
     * assignment virtual groups (org:unit:/org:position:/role: queues):
     * an IdP group change applies after one sync cycle, no re-login
     * needed, and dynamic queue tasks match their current members.
     */
    private Set<String> effectiveGroups(String tenant, String userId,
                                        Set<String> userGroups) {
        Set<String> effective = new java.util.LinkedHashSet<>(
                userGroups == null ? Set.of() : userGroups);
        effective.addAll(membership.authoritiesForUser(tenant, userId));
        effective.addAll(assignmentTargets.virtualGroupsForUser(tenant, userId));
        return effective;
    }

    public Map<String, Object> tasks(String tenantId, String assignee, boolean mine,
                                     String userId, Set<String> userGroups) {
        return tasks(tenantId, assignee, mine ? "forMe" : "open", userId, userGroups);
    }

    public Map<String, Object> tasks(String tenantId, String assignee, String filter,
                                     String userId, Set<String> userGroups) {
        String tenant = effectiveTenant(tenantId);
        userGroups = effectiveGroups(tenant, userId, userGroups);
        Map<String, Task> byId = new LinkedHashMap<>();
        taskService.createTaskQuery().list().forEach(t -> byId.put(t.getId(), t));
        cmmnTaskService.createTaskQuery().list().forEach(t -> byId.putIfAbsent(t.getId(), t));
        List<Task> tasks = new ArrayList<>(byId.values());
        tasks.removeIf(t -> !tenant.equals(effectiveTenant(t.getTenantId())));
        if (assignee != null && !assignee.isBlank()) {
            tasks.removeIf(t -> !assignee.equals(t.getAssignee()));
        }
        tasks.sort(Comparator.<Task, Date>comparing(Task::getCreateTime,
                Comparator.nullsLast(Comparator.naturalOrder())));
        List<Map<String, Object>> items = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>(Map.of(
                "open", 0, "forMe", 0, "createdByMe", 0, "unassigned", 0));
        String wanted = filter == null || filter.isBlank() ? "open" : filter;
        for (Task task : tasks) {
            Candidates candidates = candidates(task);
            boolean forMe = isMine(task, candidates, userId, userGroups);
            boolean created = isCreatedBy(task, userId);
            boolean unassigned = task.getAssignee() == null || task.getAssignee().isBlank();
            counts.merge("open", 1, Integer::sum);
            if (forMe) counts.merge("forMe", 1, Integer::sum);
            if (created) counts.merge("createdByMe", 1, Integer::sum);
            if (unassigned) counts.merge("unassigned", 1, Integer::sum);
            boolean keep = switch (wanted) {
                case "forMe", "mine" -> forMe;
                case "createdByMe" -> created;
                case "unassigned" -> unassigned;
                default -> true;
            };
            if (!keep) {
                continue;
            }
            // ABAC view: tasks whose definition policy denies view are
            // hidden from the inbox (no policy = unrestricted).
            var resource = resource(tenant, task);
            if (!resource.policyKeys().isEmpty()
                    && !securityPolicies.allowsPermission(tenant, userId,
                            userGroups, resource.policyKeys(), "task.view",
                            resource)) {
                continue;
            }
            items.add(toView(task, candidates));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        view.put("counts", counts);
        view.put("filter", wanted);
        return view;
    }

    /**
     * Claim a task for the caller under the rules in the class javadoc.
     * Returns the updated task row (same shape as the inbox items).
     */
    @Transactional
    public Map<String, Object> claim(String tenantId, String userId, Set<String> userGroups,
                                     String taskId) {
        if (userId == null || userId.isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403, ProblemIds.MISSING_USER_IDENTITY,
                    "Claiming a task requires a user identity");
        }
        userGroups = effectiveGroups(effectiveTenant(tenantId), userId, userGroups);
        ResolvedTask resolved = resolve(tenantId, taskId);
        Task task = resolved.task();
        if (userId.equals(task.getAssignee())) {
            return toView(task, resolved.candidates());
        }
        if (task.getAssignee() != null && !task.getAssignee().isBlank()) {
            throw new WorkException(ErrorCodes.TASK_ALREADY_CLAIMED, 409,
                    ProblemIds.TASK_ALREADY_CLAIMED,
                    "Task " + taskId + " is already assigned to " + task.getAssignee());
        }
        var resource = resource(effectiveTenant(tenantId), task);
        if (!resource.policyKeys().isEmpty()) {
            securityPolicies.enforcePermission(effectiveTenant(tenantId),
                    userId, userGroups, resource.policyKeys(),
                    "task.claim", resource);
        }
        if (!resolved.candidates().isEmpty()
                && !resolved.candidates().contains(userId, userGroups)) {
            throw new WorkException(ErrorCodes.TASK_NOT_CANDIDATE, 403,
                    ProblemIds.TASK_NOT_CANDIDATE,
                    "User " + userId + " is not a candidate for task " + taskId);
        }
        if (resolved.cmmn()) {
            cmmnTaskService.claim(taskId, userId);
        } else {
            taskService.claim(taskId, userId);
        }
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                taskId, null);
        ResolvedTask claimed = resolve(tenantId, taskId);
        return toView(claimed.task(), claimed.candidates());
    }

    /** Task comments (ABAC view to read, comment to add). */
    public Map<String, Object> comments(String tenantId, String userId,
                                        Set<String> userGroups,
                                        String taskId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.comment.view");
        List<Map<String, Object>> items = taskService
                .getTaskComments(taskId).stream().map(comment -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", comment.getId());
                    item.put("userId", comment.getUserId());
                    item.put("message", comment.getFullMessage());
                    item.put("time", iso(comment.getTime()));
                    return item;
                }).toList();
        return Map.of("items", items);
    }

    @Transactional
    public Map<String, Object> addComment(String tenantId, String userId,
                                          Set<String> userGroups,
                                          String taskId, String message) {
        if (message == null || message.isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 400,
                    "Comment message is required");
        }
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.comment.create");
        var comment = taskService.addComment(taskId,
                resolved.task().getProcessInstanceId(), message.trim());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", comment.getId());
        item.put("userId", userId);
        item.put("message", message.trim());
        item.put("mentions", java.util.regex.Pattern.compile("@([A-Za-z0-9_.-]+)")
                .matcher(message).results().map(m -> m.group(1)).toList());
        item.put("time", iso(comment.getTime()));
        return item;
    }

    /**
     * Task documents, backed by the unified content store (scope task).
     * Legacy engine attachments migrate lazily on first list. Response
     * shape is the old attachment shape plus a {@code content} item view.
     * ABAC view/document enforcement is unchanged.
     */
    @Transactional
    public Map<String, Object> documents(String tenantId, String userId,
                                         Set<String> userGroups,
                                         String taskId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.document.view");
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        migrationService.migrateTaskAttachments(caller, taskId);
        List<Map<String, Object>> items = contentService
                .listTaskDocuments(caller.effectiveTenant(), taskId).stream()
                .map(item -> documentView(caller, item))
                .toList();
        return Map.of("items", items);
    }

    @Transactional
    public Map<String, Object> addDocument(String tenantId, String userId,
                                           Set<String> userGroups,
                                           String taskId, String name,
                                           String description, String url,
                                           String contentBase64,
                                           String contentType) {
        if (name == null || name.isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 400,
                    "Document name is required");
        }
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.document.create");
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        byte[] bytes = null;
        if (contentBase64 != null && !contentBase64.isBlank()) {
            try {
                bytes = java.util.Base64.getDecoder()
                        .decode(contentBase64.trim());
            } catch (IllegalArgumentException e) {
                throw new WorkException(ErrorCodes.DOCUMENT_INVALID, 400,
                        ProblemIds.FILE_EMPTY,
                        "Document content is not valid base64");
            }
        }
        try {
            ContentItemEntity folder = contentService.uploadFolderForScope(caller,
                    ContentConstants.SCOPE_TASK, taskId);
            ContentItemEntity item = contentService.createLegacyFile(caller,
                    new ContentService.LegacyFileCommand(folder.getId(),
                            name.trim(), bytes, url, contentType,
                            ContentConstants.ORIGIN_TASK, description));
            return documentView(caller, item);
        } catch (ContentException e) {
            throw mapContent(e);
        }
    }

    private Map<String, Object> documentView(ContentCaller caller,
                                             ContentItemEntity item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", item.getId());
        view.put("name", item.getName());
        view.put("description", item.getDescription());
        view.put("type", item.getMimeType());
        view.put("url", item.getUrl());
        view.put("userId", item.getCreatedBy());
        view.put("time", iso(item.getCreatedAt()));
        view.put("content", contentService.itemViewFor(caller, item));
        return view;
    }

    private ContentCaller contentCaller(String tenantId, String userId,
                                        Set<String> userGroups) {
        boolean system = (userId == null || userId.isBlank())
                && (userGroups == null || userGroups.isEmpty());
        return new ContentCaller(effectiveTenant(tenantId), userId,
                userGroups == null ? Set.of() : userGroups, system);
    }

    private WorkException mapContent(ContentException e) {
        return new WorkException(ErrorCodes.DOCUMENT_INVALID, e.getStatus(),
                e.getProblemId(), e.getMessage());
    }

    private boolean isCreatedBy(Task task, String userId) {
        if (userId == null || userId.isBlank()) return false;
        if (userId.equals(task.getOwner())) return true;
        try {
            if (task.getProcessInstanceId() != null) {
                var pi = runtimeService.createProcessInstanceQuery()
                        .processInstanceId(task.getProcessInstanceId()).singleResult();
                if (pi != null && userId.equals(pi.getStartUserId())) return true;
            }
            if (task.getScopeId() != null && task.getProcessInstanceId() == null) {
                var ci = cmmnRuntimeService.createCaseInstanceQuery()
                        .caseInstanceId(task.getScopeId()).singleResult();
                if (ci != null && userId.equals(ci.getStartUserId())) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    /** Task detail: people, subtasks, comments, documents, history. */
    @Transactional
    public Map<String, Object> detail(String tenantId, String userId,
                                      Set<String> userGroups, String taskId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.view");
        Task task = resolved.task();
        List<String> watchers = new ArrayList<>();
        var links = resolved.cmmn()
                ? cmmnTaskService.getIdentityLinksForTask(taskId)
                : taskService.getIdentityLinksForTask(taskId);
        for (IdentityLink link : links) {
            if (IdentityLinkType.PARTICIPANT.equals(link.getType())
                    && link.getUserId() != null) watchers.add(link.getUserId());
        }
        List<Map<String, Object>> subtasks = new ArrayList<>();
        taskService.createTaskQuery().list().stream()
                .filter(t -> taskId.equals(t.getParentTaskId()))
                .forEach(t -> subtasks.add(toView(t, candidates(t))));
        Map<String, Object> people = new LinkedHashMap<>();
        people.put("assignee", task.getAssignee());
        people.put("owner", task.getOwner());
        people.put("candidateUsers", resolved.candidates().users());
        people.put("candidateGroups", resolved.candidates().groups());
        people.put("watchers", watchers);
        List<Map<String, Object>> history = new ArrayList<>();
        history.add(event("created", task.getCreateTime(), null, task.getName()));
        for (var c : taskService.getTaskComments(taskId)) {
            history.add(event("comment", c.getTime(), c.getUserId(), c.getFullMessage()));
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> documentItems = (List<Map<String, Object>>)
                documents(tenantId, userId, userGroups, taskId).get("items");
        for (Map<String, Object> doc : documentItems) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("type", "document");
            e.put("time", doc.get("time"));
            e.put("userId", doc.get("userId"));
            e.put("detail", doc.get("name"));
            history.add(e);
        }
        history.sort(Comparator.comparing(m -> String.valueOf(m.get("time"))));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("task", toView(task, resolved.candidates()));
        var resource = resource(effectiveTenant(tenantId), task);
        view.put("permissions", securityPolicies.permissionsFor(
                effectiveTenant(tenantId), userId,
                effectiveGroups(effectiveTenant(tenantId), userId,
                        userGroups),
                resource.policyKeys(), "task", resource));
        view.put("people", people);
        view.put("subtasks", subtasks);
        view.put("comments", comments(tenantId, userId, userGroups, taskId).get("items"));
        view.put("documents", documentItems);
        view.put("history", history);
        view.put("audit", history);
        return view;
    }

    private Map<String, Object> event(String type, Date time, String user, String detail) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("type", type); e.put("time", iso(time));
        e.put("userId", user); e.put("detail", detail);
        return e;
    }

    /** More-actions: complete/save/unclaim/delegate/reassign/due/priority/abandon. */
    @Transactional
    public Map<String, Object> action(String tenantId, String userId,
                                      Set<String> userGroups, String taskId,
                                      Map<String, Object> body) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        Task task = resolved.task();
        String action = body == null ? "" : String.valueOf(body.getOrDefault("action", ""));
        enforce(tenantId, userId, userGroups, task, switch (action) {
            case "complete" -> "task.complete";
            case "abandon" -> "task.delete";
            case "unclaim", "delegate", "reassign" ->
                    "task.change-assignee";
            default -> "task.edit";
        });
        var svc = taskService;
        Map<String, Object> vars = new LinkedHashMap<>();
        if (body != null && body.get("variables") instanceof Map<?, ?> raw) {
            raw.forEach((k, v) -> vars.put(String.valueOf(k), v));
        }
        switch (action) {
            case "save" -> svc.setVariablesLocal(taskId, vars);
            case "complete" -> {
                if (body != null && body.get("outcome") != null) {
                    vars.put("outcome", String.valueOf(body.get("outcome")));
                }
                if (task.getDelegationState() != null
                        && "PENDING".equals(task.getDelegationState().name())) {
                    svc.resolveTask(taskId, vars);
                } else if (resolved.cmmn()) {
                    cmmnTaskService.complete(taskId, vars);
                } else {
                    svc.complete(taskId, vars);
                }
                searchIndexing.markLifecycle(tenantId,
                        SearchConstants.TYPE_TASK, taskId,
                        SearchConstants.STATUS_COMPLETED);
                return Map.of("taskId", taskId, "action", action, "completed", true);
            }
            case "unclaim" -> svc.unclaim(taskId);
            case "delegate" -> svc.delegateTask(taskId, required(body, "assignee"));
            case "reassign" -> svc.setAssignee(taskId, required(body, "assignee"));
            case "dueDate" -> svc.setDueDate(taskId, body.get("dueDate") == null
                    ? null : Date.from(Instant.parse(String.valueOf(body.get("dueDate")))));
            case "priority" -> svc.setPriority(taskId,
                    Integer.parseInt(String.valueOf(body.get("priority"))));
            case "abandon" -> {
                String reason = body == null || body.get("reason") == null
                        ? "abandoned" : String.valueOf(body.get("reason"));
                taskService.addComment(taskId, task.getProcessInstanceId(),
                        "Abandon: " + reason);
                if (resolved.cmmn() && task.getScopeId() != null) {
                    // Terminate the plan item so the case advances correctly.
                    var planItems = cmmnRuntimeService.createPlanItemInstanceQuery()
                            .caseInstanceId(task.getScopeId()).list();
                    var match = planItems.stream()
                            .filter(pi -> taskId.equals(pi.getReferenceId()))
                            .findFirst();
                    if (match.isPresent()) {
                        cmmnRuntimeService.terminatePlanItemInstance(match.get().getId());
                    } else {
                        svc.deleteTask(taskId, reason);
                    }
                } else {
                    svc.deleteTask(taskId, reason);
                }
                searchIndexing.markLifecycle(tenantId,
                        SearchConstants.TYPE_TASK, taskId,
                        SearchConstants.STATUS_DELETED);
                return Map.of("taskId", taskId, "action", action, "abandoned", true);
            }
            default -> throw new WorkException(ErrorCodes.FORBIDDEN, 400,
                    "Unknown task action " + action);
        }
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                taskId, null);
        ResolvedTask updated = resolve(tenantId, taskId);
        return toView(updated.task(), updated.candidates());
    }

    private String required(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        if (v == null || String.valueOf(v).isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 400, key + " is required");
        }
        return String.valueOf(v).trim();
    }

    @Transactional
    public Map<String, Object> createSubtask(String tenantId, String userId,
                                             Set<String> userGroups, String taskId,
                                             Map<String, Object> body) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.edit");
        var svc = taskService;
        Task sub = svc.newTask();
        sub.setName(required(body, "name"));
        sub.setParentTaskId(taskId);
        sub.setTenantId(resolved.task().getTenantId());
        if (body.get("assignee") != null) sub.setAssignee(String.valueOf(body.get("assignee")));
        if (body.get("dueDate") != null) {
            sub.setDueDate(Date.from(Instant.parse(String.valueOf(body.get("dueDate")))));
        }
        svc.saveTask(sub);
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                sub.getId(), null);
        return toView(sub, new Candidates(List.of(), List.of()));
    }

    @Transactional
    public Map<String, Object> watcher(String tenantId, String userId,
                                       Set<String> userGroups, String taskId,
                                       Map<String, Object> body) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(), "assign");
        String watcher = required(body, "userId");
        var svc = taskService;
        if (Boolean.TRUE.equals(body.get("remove"))) {
            svc.deleteUserIdentityLink(taskId, watcher, IdentityLinkType.PARTICIPANT);
        } else {
            svc.addUserIdentityLink(taskId, watcher, IdentityLinkType.PARTICIPANT);
        }
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                taskId, null);
        return detail(tenantId, userId, userGroups, taskId);
    }

    @Transactional
    public byte[] documentContent(String tenantId, String userId,
                                  Set<String> userGroups, String taskId,
                                  String documentId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.document.view");
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        migrationService.migrateTaskAttachments(caller, taskId);
        try {
            return contentService.taskDocumentBytes(
                    caller.effectiveTenant(), taskId, documentId);
        } catch (ContentException e) {
            if (ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE
                    .equals(e.getProblemId())) {
                // Legacy URL attachment: no bytes to download.
                throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404,
                        ProblemIds.DOCUMENT_CONTENT_NOT_AVAILABLE,
                        "Document has no downloadable content");
            }
            throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404,
                    ProblemIds.TASK_NOT_FOUND, "Document not found");
        }
    }

    /**
     * Fine-permission enforcement (task.* matrix keys; legacy
     * policies fall back to the coarse action inside
     * SecurityPolicyService). Coarse actions still work.
     */
    private void enforce(String tenantId, String userId,
                         Set<String> userGroups, Task task, String action) {
        String tenant = effectiveTenant(tenantId);
        Set<String> groups = effectiveGroups(tenant, userId, userGroups);
        var resource = resource(tenant, task);
        if (!resource.policyKeys().isEmpty()) {
            if (action.contains(".")) {
                securityPolicies.enforcePermission(tenant, userId, groups,
                        resource.policyKeys(), action, resource);
            } else {
                securityPolicies.enforce(tenant, userId, groups,
                        resource.policyKeys(), action, resource);
            }
        }
    }

    private boolean isMine(Task task, Candidates candidates, String userId, Set<String> userGroups) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        return userId.equals(task.getAssignee()) || candidates.contains(userId, userGroups);
    }

    private ResolvedTask resolve(String tenantId, String taskId) {
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        boolean cmmn = false;
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(taskId).singleResult();
            cmmn = task != null;
        }
        if (task == null || !effectiveTenant(tenantId).equals(effectiveTenant(task.getTenantId()))) {
            throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404, ProblemIds.TASK_NOT_FOUND,
                    "Task " + taskId + " not found");
        }
        if (task.getScopeDefinitionId() != null && task.getProcessDefinitionId() == null) {
            cmmn = true;
        }
        return new ResolvedTask(task, cmmn, candidates(task, cmmn));
    }

    private Candidates candidates(Task task) {
        boolean cmmn = task.getScopeDefinitionId() != null && task.getProcessDefinitionId() == null;
        return candidates(task, cmmn);
    }

    private Candidates candidates(Task task, boolean cmmn) {
        List<IdentityLink> links = cmmn
                ? cmmnTaskService.getIdentityLinksForTask(task.getId())
                : taskService.getIdentityLinksForTask(task.getId());
        List<String> users = new ArrayList<>();
        List<String> groups = new ArrayList<>();
        for (IdentityLink link : links) {
            if (!IdentityLinkType.CANDIDATE.equals(link.getType())) {
                continue;
            }
            if (link.getUserId() != null && !link.getUserId().isBlank()
                    && !users.contains(link.getUserId())) {
                users.add(link.getUserId());
            }
            if (link.getGroupId() != null && !link.getGroupId().isBlank()
                    && !groups.contains(link.getGroupId())) {
                groups.add(link.getGroupId());
            }
        }
        users.sort(String::compareTo);
        groups.sort(String::compareTo);
        return new Candidates(List.copyOf(users), List.copyOf(groups));
    }

    private Map<String, Object> toView(Task task, Candidates candidates) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("taskId", task.getId());
        item.put("id", task.getId());
        item.put("status", task.getAssignee() == null ? "unassigned" : "assigned");
        item.put("definitionKey", task.getTaskDefinitionKey());
        item.put("caseInstanceId", task.getScopeId());
        item.put("name", task.getName());
        item.put("assignee", task.getAssignee());
        item.put("candidateUsers", candidates.users());
        item.put("candidateGroups", candidates.groups());
        item.put("createTime", iso(task.getCreateTime()));
        item.put("dueDate", iso(task.getDueDate()));
        item.put("priority", task.getPriority());
        item.put("owner", task.getOwner());
        item.put("parentTaskId", task.getParentTaskId());
        item.put("delegationState", task.getDelegationState() == null ? null
                : task.getDelegationState().name());
        item.put("cmmn", task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null);
        item.put("processInstanceId", task.getProcessInstanceId());
        item.put("formKey", formTaskService.formKeyFor(task));
        item.put("sla", slaView(task));
        return item;
    }

    private Map<String, Object> slaView(Task task) {
        SlaInstanceEntity instance = slaInstanceRepository
                .findFirstByTaskIdOrderByIdDesc(task.getId())
                .or(() -> slaInstanceRepository
                        .findFirstByScopeTypeAndScopeIdOrderByIdDesc(ScopeTypes.TASK, task.getId()))
                .orElse(null);
        if (instance == null) {
            return null;
        }
        boolean breached = instance.isCompletionBreached() || instance.isReactionBreached()
                || InstanceStates.ACTIVE.equals(instance.getState())
                        && instance.getCompletionDue() != null
                        && Instant.now().isAfter(instance.getCompletionDue());
        Map<String, Object> sla = new LinkedHashMap<>();
        sla.put("state", instance.getState());
        sla.put("completionDue", iso(instance.getCompletionDue()));
        sla.put("reactionDue", iso(instance.getReactionDue()));
        sla.put("breached", breached);
        return sla;
    }

    private String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? WorkDefaults.DEFAULT_TENANT : tenantId;
    }

    private String iso(Date date) {
        return date == null ? null : date.toInstant().toString();
    }

    private String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
