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
import com.example.spike.sla.api.SlaSummaryView;
import com.example.spike.sla.application.SlaSummaryService;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.work.domain.ErrorCodes;
import com.example.spike.work.domain.ProblemIds;
import com.example.spike.work.domain.WorkDefaults;
import com.example.spike.work.domain.WorkException;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Work inbox: open BPMN + CMMN tasks of the caller's tenant (blank Flowable
 * tenant reads as the default tenant, matching the Form module), oldest
 * first. Each row carries the attached form key (form:reference or
 * flowable:formKey, null when none), the candidate users/groups from the
 * task identity links, and the task-scope SLA indicator summary
 * ({@link SlaSummaryView}: state, status, definitionKey/Version,
 * completionDue, reactionDue, dueAt, minutesRemaining, breached, timezone,
 * suspendedAt, suspendedTotalSeconds) or null when the task has no SLA.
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
    private final SlaSummaryService slaSummaryService;
    private final CanonicalMembershipService membership;
    private final AssignmentTargetService assignmentTargets;
    private final SecurityPolicyService securityPolicies;
    private final AbacResourceService abacResources;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final ContentService contentService;
    private final LegacyContentMigrationService migrationService;
    private final SearchIndexingService searchIndexing;
    private final HistoryService historyService;

    public WorkTaskService(TaskService taskService, CmmnTaskService cmmnTaskService,
                           FormTaskService formTaskService,
                           SlaInstanceRepository slaInstanceRepository,
                           SlaSummaryService slaSummaryService,
                           CanonicalMembershipService membership,
                           AssignmentTargetService assignmentTargets,
                           SecurityPolicyService securityPolicies,
                           AbacResourceService abacResources,
                           RuntimeService runtimeService,
                           CmmnRuntimeService cmmnRuntimeService,
                           ContentService contentService,
                           LegacyContentMigrationService migrationService,
                           SearchIndexingService searchIndexing,
                           HistoryService historyService) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.formTaskService = formTaskService;
        this.slaInstanceRepository = slaInstanceRepository;
        this.slaSummaryService = slaSummaryService;
        this.membership = membership;
        this.assignmentTargets = assignmentTargets;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.contentService = contentService;
        this.migrationService = migrationService;
        this.searchIndexing = searchIndexing;
        this.historyService = historyService;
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
        return tasks(tenantId, assignee, mine ? "mine" : "open", userId,
                userGroups, 0, 0, null);
    }

    public Map<String, Object> tasks(String tenantId, String assignee, String filter,
                                     String userId, Set<String> userGroups) {
        return tasks(tenantId, assignee, filter, userId, userGroups, 0, 0, null);
    }

    /**
     * T1 inbox semantics [observed-demo 2026-12-18]: filters
     * mine (For me) / unassigned / open / completed / all — there is
     * no "Created by me" task filter. Default sort: mine/unassigned/
     * open = dueDate asc (no due last), priority desc, createTime
     * desc; completed = endTime desc; all = createTime desc.
     * Pagination start/size (size &lt;= 0 = all rows, internal
     * callers); {@code total} counts the filtered set before paging.
     * Completed rows come from historic task instances (endTime set,
     * no delete reason — abandoned/deleted tasks are in neither
     * completed nor all). Counts are computed after ABAC view
     * filtering so denied tasks do not leak through chip counts.
     */
    public Map<String, Object> tasks(String tenantId, String assignee, String filter,
                                     String userId, Set<String> userGroups,
                                     int start, int size, String query) {
        String tenant = effectiveTenant(tenantId);
        userGroups = effectiveGroups(tenant, userId, userGroups);
        String wanted = normalizeFilter(filter);
        String needle = query == null || query.isBlank()
                ? null : query.trim().toLowerCase();

        Map<String, Task> byId = new LinkedHashMap<>();
        taskService.createTaskQuery().list().forEach(t -> byId.put(t.getId(), t));
        cmmnTaskService.createTaskQuery().list().forEach(t -> byId.putIfAbsent(t.getId(), t));
        List<Task> open = new ArrayList<>();
        for (Task task : byId.values()) {
            if (!tenant.equals(effectiveTenant(task.getTenantId()))) continue;
            if (assignee != null && !assignee.isBlank()
                    && !assignee.equals(task.getAssignee())) continue;
            var resource = resource(tenant, task);
            if (!resource.policyKeys().isEmpty()
                    && !securityPolicies.allowsPermission(tenant, userId,
                            userGroups, resource.policyKeys(), "task.view",
                            resource)) {
                continue;
            }
            open.add(task);
        }
        List<HistoricTaskInstance> completed = historicCompleted(tenant);
        if (assignee != null && !assignee.isBlank()) {
            completed.removeIf(t -> !assignee.equals(t.getAssignee()));
        }

        Map<String, Integer> counts = new LinkedHashMap<>();
        int mineCount = 0;
        int unassignedCount = 0;
        for (Task task : open) {
            if (isMine(task, candidates(task), userId, userGroups)) mineCount++;
            if (isUnassigned(task)) unassignedCount++;
        }
        counts.put("mine", mineCount);
        counts.put("forMe", mineCount);
        counts.put("unassigned", unassignedCount);
        counts.put("open", open.size());
        counts.put("completed", completed.size());
        counts.put("all", open.size() + completed.size());

        List<Map<String, Object>> rows = new ArrayList<>();
        if (wanted.equals("completed") || wanted.equals("all")) {
            List<HistoricTaskInstance> sorted = new ArrayList<>(completed);
            sorted.sort(Comparator.comparing(
                    HistoricTaskInstance::getEndTime,
                    Comparator.nullsLast(Comparator.reverseOrder())));
            for (HistoricTaskInstance task : sorted) {
                if (needle == null || nameMatches(task.getName(), needle)) {
                    rows.add(toHistoricView(task));
                }
            }
        }
        if (!wanted.equals("completed")) {
            List<Task> selected = new ArrayList<>();
            for (Task task : open) {
                boolean keep = switch (wanted) {
                    case "mine" -> isMine(task, candidates(task), userId, userGroups);
                    case "unassigned" -> isUnassigned(task);
                    default -> true;
                };
                if (keep && (needle == null
                        || nameMatches(task.getName(), needle))) {
                    selected.add(task);
                }
            }
            selected.sort(wanted.equals("all")
                    ? Comparator.comparing(Task::getCreateTime,
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    : openSort());
            List<Map<String, Object>> openRows = selected.stream()
                    .map(t -> toView(t, candidates(t))).toList();
            if (wanted.equals("all")) {
                rows.addAll(openRows);
                rows.sort(Comparator.comparing(
                        (Map<String, Object> row) ->
                                String.valueOf(row.get("createTime")),
                        Comparator.reverseOrder()));
            } else {
                rows = new ArrayList<>(openRows);
            }
        }
        int total = rows.size();
        int from = Math.max(0, Math.min(start, total));
        int to = size <= 0 ? total : Math.min(total, from + size);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", new ArrayList<>(rows.subList(from, to)));
        view.put("total", total);
        view.put("start", from);
        view.put("size", size <= 0 ? total : size);
        view.put("counts", counts);
        view.put("filter", wanted);
        return view;
    }

    private String normalizeFilter(String filter) {
        String wanted = filter == null || filter.isBlank()
                ? "open" : filter.trim();
        return switch (wanted) {
            case "mine", "forMe" -> "mine";
            case "unassigned", "open", "completed", "all" -> wanted;
            default -> throw new WorkException(
                    ErrorCodes.TASK_FILTER_INVALID, 400,
                    ProblemIds.TASK_FILTER_INVALID,
                    "Unknown task filter " + wanted
                            + " (mine|unassigned|open|completed|all)");
        };
    }

    private Comparator<Task> openSort() {
        return Comparator
                .comparing(Task::getDueDate,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Comparator.comparingInt(Task::getPriority)
                        .reversed())
                .thenComparing(Task::getCreateTime,
                        Comparator.nullsLast(Comparator.reverseOrder()));
    }

    private boolean isUnassigned(Task task) {
        return task.getAssignee() == null || task.getAssignee().isBlank();
    }

    private boolean nameMatches(String name, String needle) {
        return name != null && name.toLowerCase().contains(needle);
    }

    private List<HistoricTaskInstance> historicCompleted(String tenant) {
        List<HistoricTaskInstance> completed = new ArrayList<>();
        for (HistoricTaskInstance task : historyService
                .createHistoricTaskInstanceQuery().finished().list()) {
            if (!tenant.equals(effectiveTenant(task.getTenantId()))) continue;
            if (task.getEndTime() == null) continue;
            if (task.getDeleteReason() != null
                    && !task.getDeleteReason().isBlank()) continue;
            completed.add(task);
        }
        return completed;
    }

    /** Historic (completed) task of the tenant, or null. */
    private HistoricTaskInstance historicTask(String tenantId, String taskId) {
        HistoricTaskInstance task = historyService
                .createHistoricTaskInstanceQuery().taskId(taskId)
                .singleResult();
        if (task == null || !effectiveTenant(tenantId)
                .equals(effectiveTenant(task.getTenantId()))) {
            return null;
        }
        return task;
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
        withAuthenticatedUser(userId, () -> {
            if (resolved.cmmn()) {
                cmmnTaskService.claim(taskId, userId);
            } else {
                taskService.claim(taskId, userId);
            }
        });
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
        return Map.of("items", commentViews(taskId));
    }

    private List<Map<String, Object>> commentViews(String taskId) {
        List<Map<String, Object>> items = new ArrayList<>(
                taskService.getTaskComments(taskId).stream().map(comment -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", comment.getId());
                    item.put("userId", comment.getUserId());
                    item.put("message", comment.getFullMessage());
                    item.put("time", iso(comment.getTime()));
                    return item;
                }).toList());
        items.sort(Comparator.comparing(
                item -> String.valueOf(item.get("time"))));
        return items;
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
        var comment = withAuthenticatedUser(userId, () ->
                taskService.addComment(taskId,
                        resolved.task().getProcessInstanceId(),
                        message.trim()));
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", comment.getId());
        item.put("userId", comment.getUserId() != null
                ? comment.getUserId() : userId);
        item.put("message", message.trim());
        item.put("mentions", java.util.regex.Pattern.compile("@([A-Za-z0-9_.-]+)")
                .matcher(message).results().map(m -> m.group(1)).toList());
        item.put("time", iso(comment.getTime()));
        return item;
    }

    /**
     * Edit own comment (task.comment.edit; another user's comment
     * needs the same permission and is still refused unless the
     * caller authored it or holds task.delete-level ownership via
     * ABAC — own semantics, demo permission split observed).
     */
    @Transactional
    public Map<String, Object> editComment(String tenantId, String userId,
                                           Set<String> userGroups,
                                           String taskId, String commentId,
                                           String message) {
        if (message == null || message.isBlank()) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 400,
                    "Comment message is required");
        }
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.comment.edit");
        var comment = requiredComment(taskId, commentId);
        if (comment.getUserId() != null
                && !comment.getUserId().equals(userId)) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    "Only the comment author can edit it");
        }
        comment.setFullMessage(message.trim());
        taskService.saveComment(comment);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", comment.getId());
        item.put("userId", comment.getUserId());
        item.put("message", message.trim());
        item.put("time", iso(comment.getTime()));
        return item;
    }

    @Transactional
    public Map<String, Object> deleteComment(String tenantId, String userId,
                                             Set<String> userGroups,
                                             String taskId,
                                             String commentId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.comment.delete");
        var comment = requiredComment(taskId, commentId);
        if (comment.getUserId() != null
                && !comment.getUserId().equals(userId)) {
            throw new WorkException(ErrorCodes.FORBIDDEN, 403,
                    "Only the comment author can delete it");
        }
        taskService.deleteComment(commentId);
        return Map.of("id", commentId, "deleted", true);
    }

    private org.flowable.engine.task.Comment requiredComment(
            String taskId, String commentId) {
        var comment = taskService.getComment(commentId);
        if (comment == null || !taskId.equals(comment.getTaskId())) {
            throw new WorkException(ErrorCodes.TASK_NOT_FOUND, 404,
                    ProblemIds.TASK_NOT_FOUND, "Comment not found");
        }
        return comment;
    }

    /** Run with the caller as engine-authenticated user (task log). */
    private <T> T withAuthenticatedUser(String userId,
                                        java.util.function.Supplier<T> run) {
        String previous = Authentication.getAuthenticatedUserId();
        try {
            Authentication.setAuthenticatedUserId(userId);
            return run.get();
        } finally {
            Authentication.setAuthenticatedUserId(previous);
        }
    }

    private void withAuthenticatedUser(String userId, Runnable run) {
        withAuthenticatedUser(userId, () -> {
            run.run();
            return null;
        });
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

    /**
     * Task detail: people, subtasks, comments, documents, typed
     * History (historic task log entries [observed-demo]). There is
     * no Audit tab on a task — audit-trail belongs to case/process
     * scope. A completed task resolves from historic instances and
     * is read-only ({@code state=completed}, no permissions).
     */
    @Transactional
    public Map<String, Object> detail(String tenantId, String userId,
                                      Set<String> userGroups, String taskId) {
        ResolvedTask resolved;
        try {
            resolved = resolve(tenantId, taskId);
        } catch (WorkException notOpen) {
            HistoricTaskInstance historic = historicTask(tenantId, taskId);
            if (historic == null || historic.getEndTime() == null) {
                throw notOpen;
            }
            return historicDetail(tenantId, userId, userGroups, historic);
        }
        enforce(tenantId, userId, userGroups, resolved.task(),
                "task.view");
        Task task = resolved.task();
        List<String> watchers = new ArrayList<>();
        List<String> participants = new ArrayList<>();
        var links = resolved.cmmn()
                ? cmmnTaskService.getIdentityLinksForTask(taskId)
                : taskService.getIdentityLinksForTask(taskId);
        for (IdentityLink link : links) {
            if (IdentityLinkType.PARTICIPANT.equals(link.getType())
                    && link.getUserId() != null) {
                watchers.add(link.getUserId());
                participants.add(link.getUserId());
            }
        }
        List<Map<String, Object>> subtasks = subtaskViews(taskId);
        Map<String, Object> people = new LinkedHashMap<>();
        people.put("assignee", task.getAssignee());
        people.put("owner", task.getOwner());
        people.put("candidateUsers", resolved.candidates().users());
        people.put("candidateGroups", resolved.candidates().groups());
        people.put("watchers", watchers);
        people.put("participants", participants);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> documentItems = (List<Map<String, Object>>)
                documents(tenantId, userId, userGroups, taskId).get("items");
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
        view.put("history", typedHistory(taskId, task.getCreateTime(),
                null, task.getName()));
        return view;
    }

    private Map<String, Object> historicDetail(String tenantId, String userId,
                                               Set<String> userGroups,
                                               HistoricTaskInstance task) {
        List<String> participants = new ArrayList<>();
        List<String> candidateUsers = new ArrayList<>();
        List<String> candidateGroups = new ArrayList<>();
        try {
            for (var link : historyService
                    .getHistoricIdentityLinksForTask(task.getId())) {
                if (IdentityLinkType.PARTICIPANT.equals(link.getType())
                        && link.getUserId() != null) {
                    participants.add(link.getUserId());
                }
                if (IdentityLinkType.CANDIDATE.equals(link.getType())) {
                    if (link.getUserId() != null) {
                        candidateUsers.add(link.getUserId());
                    }
                    if (link.getGroupId() != null) {
                        candidateGroups.add(link.getGroupId());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Historic identity links are best-effort presentation.
        }
        Map<String, Object> people = new LinkedHashMap<>();
        people.put("assignee", task.getAssignee());
        people.put("owner", task.getOwner());
        people.put("candidateUsers", candidateUsers);
        people.put("candidateGroups", candidateGroups);
        people.put("watchers", participants);
        people.put("participants", participants);
        ContentCaller caller = contentCaller(tenantId, userId, userGroups);
        List<Map<String, Object>> documentItems = List.of();
        try {
            documentItems = contentService
                    .listTaskDocuments(caller.effectiveTenant(), task.getId())
                    .stream().map(item -> documentView(caller, item))
                    .toList();
        } catch (RuntimeException ignored) {
            // Completed task without a document folder.
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("task", toHistoricView(task));
        view.put("permissions", List.of());
        view.put("people", people);
        view.put("subtasks", subtaskViews(task.getId()));
        view.put("comments", commentViews(task.getId()));
        view.put("documents", documentItems);
        view.put("history", typedHistory(task.getId(), task.getStartTime(),
                task.getEndTime(), task.getName()));
        return view;
    }

    /** Open + completed subtasks of a task, open first. */
    private List<Map<String, Object>> subtaskViews(String taskId) {
        List<Map<String, Object>> subtasks = new ArrayList<>();
        Set<String> seen = new java.util.LinkedHashSet<>();
        taskService.createTaskQuery().list().stream()
                .filter(t -> taskId.equals(t.getParentTaskId()))
                .forEach(t -> {
                    seen.add(t.getId());
                    subtasks.add(toView(t, candidates(t)));
                });
        historyService.createHistoricTaskInstanceQuery().finished().list()
                .stream()
                .filter(t -> taskId.equals(t.getParentTaskId())
                        && !seen.contains(t.getId())
                        && t.getEndTime() != null
                        && (t.getDeleteReason() == null
                                || t.getDeleteReason().isBlank()))
                .forEach(t -> subtasks.add(toHistoricView(t)));
        return subtasks;
    }

    /**
     * Typed History: historic task log entries (USER_TASK_CREATED,
     * USER_TASK_ASSIGNEE_CHANGED, USER_TASK_DUEDATE_CHANGED,
     * USER_TASK_PRIORITY_CHANGED, USER_TASK_NAME_CHANGED,
     * USER_TASK_IDENTITY_LINK_ADDED/REMOVED, USER_TASK_COMPLETED…)
     * with userId + timestamp + data [observed-write-probe]. When
     * the engine recorded no log (history level), synthesize the
     * created/completed entries from the task itself.
     */
    private List<Map<String, Object>> typedHistory(String taskId,
                                                   Date created,
                                                   Date ended,
                                                   String name) {
        List<Map<String, Object>> history = new ArrayList<>();
        try {
            historyService.createHistoricTaskLogEntryQuery()
                    .taskId(taskId).orderByLogNumber().asc().list()
                    .forEach(entry -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("type", entry.getType());
                        item.put("time", iso(entry.getTimeStamp()));
                        item.put("userId", entry.getUserId());
                        item.put("detail", entry.getData());
                        item.put("data", entry.getData());
                        history.add(item);
                    });
        } catch (RuntimeException ignored) {
            // Fall through to synthesized entries.
        }
        if (history.isEmpty()) {
            history.add(event("USER_TASK_CREATED", created, null, name));
            if (ended != null) {
                history.add(event("USER_TASK_COMPLETED", ended, null, name));
            }
        }
        return history;
    }

    private Map<String, Object> event(String type, Date time, String user, String detail) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("type", type); e.put("time", iso(time));
        e.put("userId", user); e.put("detail", detail);
        e.put("data", detail);
        return e;
    }

    /**
     * More-actions: save (real form draft), complete (claim-first
     * guard, subtask cascade, next involved task), rename,
     * description, unclaim/delegate/reassign/due/priority/abandon.
     * Delegate/unclaim/abandon are own-extension on engine actions
     * (Work UI of the demo does not expose them [observed-bundle]).
     */
    @Transactional
    public Map<String, Object> action(String tenantId, String userId,
                                      Set<String> userGroups, String taskId,
                                      Map<String, Object> body) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        Task task = resolved.task();
        String action = body == null ? "" : String.valueOf(body.getOrDefault("action", ""));
        enforce(tenantId, userId, userGroups, task, switch (action) {
            case "complete" -> "task.complete";
            case "abandon", "delete" -> "task.delete";
            case "unclaim", "delegate", "reassign" ->
                    "task.change-assignee";
            case "rename", "name" -> "task.name.edit";
            default -> "task.edit";
        });
        var svc = taskService;
        Map<String, Object> vars = new LinkedHashMap<>();
        if (body != null && body.get("variables") instanceof Map<?, ?> raw) {
            raw.forEach((k, v) -> vars.put(String.valueOf(k), v));
        }
        switch (action) {
            case "save" -> {
                // T3 save-form: keep the real entered form values as
                // task-local draft variables (mandatory fields may be
                // missing); reopening the form reads them back through
                // the task variables. No completion.
                Map<String, Object> draft = new LinkedHashMap<>(vars);
                draft.put("draftSavedAt", Instant.now().toString());
                withAuthenticatedUser(userId,
                        () -> svc.setVariablesLocal(taskId, draft));
                searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                        taskId, null);
                ResolvedTask updated = resolve(tenantId, taskId);
                Map<String, Object> view = new LinkedHashMap<>(
                        toView(updated.task(), updated.candidates()));
                view.put("saved", true);
                view.put("draftSavedAt", draft.get("draftSavedAt"));
                view.put("savedVariables", new ArrayList<>(vars.keySet()));
                return view;
            }
            case "complete" -> {
                boolean delegationPending = task.getDelegationState() != null
                        && "PENDING".equals(task.getDelegationState().name());
                if (isUnassigned(task) && !delegationPending) {
                    throw new WorkException(ErrorCodes.TASK_NOT_CLAIMED,
                            409, ProblemIds.TASK_NOT_CLAIMED,
                            "Task " + taskId + " is unassigned; claim it"
                                    + " before completing");
                }
                if (body != null && body.get("outcome") != null) {
                    vars.put("outcome", String.valueOf(body.get("outcome")));
                }
                String processInstanceId = task.getProcessInstanceId();
                String scopeId = task.getScopeId();
                withAuthenticatedUser(userId, () -> {
                    completeOpenSubtasks(taskId);
                    if (delegationPending) {
                        svc.resolveTask(taskId, vars);
                    } else if (resolved.cmmn()) {
                        cmmnTaskService.complete(taskId, vars);
                    } else {
                        svc.complete(taskId, vars);
                    }
                });
                searchIndexing.markLifecycle(tenantId,
                        SearchConstants.TYPE_TASK, taskId,
                        SearchConstants.STATUS_COMPLETED);
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("taskId", taskId);
                view.put("action", action);
                view.put("completed", true);
                Map<String, Object> next = nextInvolvedTask(tenantId,
                        userId, userGroups, processInstanceId, scopeId);
                view.put("nextTask", next);
                view.put("nextTaskId", next == null ? null : next.get("taskId"));
                return view;
            }
            case "rename", "name" -> withAuthenticatedUser(userId, () -> {
                task.setName(required(body, "name"));
                svc.saveTask(task);
            });
            case "description" -> withAuthenticatedUser(userId, () -> {
                task.setDescription(body.get("description") == null ? null
                        : String.valueOf(body.get("description")));
                svc.saveTask(task);
            });
            case "unclaim" -> withAuthenticatedUser(userId,
                    () -> svc.unclaim(taskId));
            case "delegate" -> withAuthenticatedUser(userId,
                    () -> svc.delegateTask(taskId, required(body, "assignee")));
            case "reassign" -> withAuthenticatedUser(userId,
                    () -> svc.setAssignee(taskId,
                            body.get("assignee") == null ? null
                                    : String.valueOf(body.get("assignee"))));
            case "dueDate" -> withAuthenticatedUser(userId,
                    () -> svc.setDueDate(taskId, body.get("dueDate") == null
                            ? null : Date.from(Instant.parse(
                                    String.valueOf(body.get("dueDate"))))));
            case "priority" -> withAuthenticatedUser(userId,
                    () -> svc.setPriority(taskId,
                            Integer.parseInt(String.valueOf(body.get("priority")))));
            case "abandon", "delete" -> {
                String reason = body == null || body.get("reason") == null
                        ? "abandoned" : String.valueOf(body.get("reason"));
                withAuthenticatedUser(userId, () -> {
                    taskService.addComment(taskId,
                            task.getProcessInstanceId(),
                            "Abandon: " + reason);
                    deleteOpenSubtasks(taskId, reason);
                    if (resolved.cmmn() && task.getScopeId() != null) {
                        // Terminate the plan item so the case advances.
                        var planItems = cmmnRuntimeService
                                .createPlanItemInstanceQuery()
                                .caseInstanceId(task.getScopeId()).list();
                        var match = planItems.stream()
                                .filter(pi -> taskId.equals(pi.getReferenceId()))
                                .findFirst();
                        if (match.isPresent()) {
                            cmmnRuntimeService
                                    .terminatePlanItemInstance(match.get().getId());
                        } else {
                            svc.deleteTask(taskId, reason);
                        }
                    } else {
                        svc.deleteTask(taskId, reason);
                    }
                });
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

    /** Cascade [observed-write-probe]: completing a parent closes
     *  its open subtasks (historic endTime, no delete reason). */
    private void completeOpenSubtasks(String taskId) {
        taskService.createTaskQuery().list().stream()
                .filter(t -> taskId.equals(t.getParentTaskId()))
                .toList()
                .forEach(sub -> {
                    completeOpenSubtasks(sub.getId());
                    taskService.complete(sub.getId());
                });
    }

    private void deleteOpenSubtasks(String taskId, String reason) {
        taskService.createTaskQuery().list().stream()
                .filter(t -> taskId.equals(t.getParentTaskId()))
                .toList()
                .forEach(sub -> {
                    deleteOpenSubtasks(sub.getId(), reason);
                    taskService.deleteTask(sub.getId(), reason);
                });
    }

    /**
     * Next involved task after completion [observed-bundle
     * next-involved-task]: first open task in the same process/case
     * scope the caller is involved in (assignee/candidate), in
     * default inbox sort; null when none.
     */
    private Map<String, Object> nextInvolvedTask(String tenantId,
                                                 String userId,
                                                 Set<String> userGroups,
                                                 String processInstanceId,
                                                 String scopeId) {
        String tenant = effectiveTenant(tenantId);
        Set<String> groups = effectiveGroups(tenant, userId, userGroups);
        Map<String, Task> byId = new LinkedHashMap<>();
        taskService.createTaskQuery().list().forEach(t -> byId.put(t.getId(), t));
        cmmnTaskService.createTaskQuery().list()
                .forEach(t -> byId.putIfAbsent(t.getId(), t));
        List<Task> involved = new ArrayList<>();
        for (Task task : byId.values()) {
            if (!tenant.equals(effectiveTenant(task.getTenantId()))) continue;
            boolean sameScope = processInstanceId != null
                    && processInstanceId.equals(task.getProcessInstanceId())
                    || scopeId != null && scopeId.equals(task.getScopeId());
            if (!sameScope) continue;
            if (isMine(task, candidates(task), userId, groups)) {
                involved.add(task);
            }
        }
        involved.sort(openSort());
        return involved.isEmpty() ? null
                : toView(involved.get(0), candidates(involved.get(0)));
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
        Task sub = newStandaloneTask(tenantId, userId, body);
        sub.setParentTaskId(taskId);
        sub.setTenantId(resolved.task().getTenantId());
        withAuthenticatedUser(userId, () -> taskService.saveTask(sub));
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                sub.getId(), null);
        return toView(sub, new Candidates(List.of(), List.of()));
    }

    /**
     * T8 ad-hoc task [observed-write-probe]: standalone, owner is
     * the creator, no scope/form; name required, assignee/due/
     * description/priority optional. Appears in mine/open/all.
     */
    @Transactional
    public Map<String, Object> createAdHocTask(String tenantId, String userId,
                                               Set<String> userGroups,
                                               Map<String, Object> body) {
        Task task = newStandaloneTask(tenantId, userId,
                body == null ? Map.of() : body);
        String tenant = effectiveTenant(tenantId);
        task.setTenantId(WorkDefaults.DEFAULT_TENANT.equals(tenant)
                ? null : tenant);
        withAuthenticatedUser(userId, () -> taskService.saveTask(task));
        searchIndexing.scheduleRefresh(SearchConstants.TYPE_TASK,
                task.getId(), null);
        ResolvedTask created = resolve(tenantId, task.getId());
        return toView(created.task(), created.candidates());
    }

    private Task newStandaloneTask(String tenantId, String userId,
                                   Map<String, Object> body) {
        Map<String, Object> safe = body == null ? Map.of() : body;
        Task task = taskService.newTask();
        task.setName(required(safe, "name"));
        if (userId != null && !userId.isBlank()) {
            task.setOwner(userId);
        }
        if (safe.get("assignee") != null
                && !String.valueOf(safe.get("assignee")).isBlank()) {
            task.setAssignee(String.valueOf(safe.get("assignee")).trim());
        }
        if (safe.get("description") != null) {
            task.setDescription(String.valueOf(safe.get("description")));
        }
        if (safe.get("dueDate") != null
                && !String.valueOf(safe.get("dueDate")).isBlank()) {
            task.setDueDate(Date.from(Instant.parse(
                    String.valueOf(safe.get("dueDate")))));
        }
        if (safe.get("priority") != null) {
            task.setPriority(Integer.parseInt(
                    String.valueOf(safe.get("priority"))));
        }
        return task;
    }

    /**
     * People identity links: type participant (demo label
     * "Candidate", sees the task in Open) or candidate; watcher is
     * the legacy alias for participant. Permission follows the
     * identitylink matrix keys.
     */
    @Transactional
    public Map<String, Object> watcher(String tenantId, String userId,
                                       Set<String> userGroups, String taskId,
                                       Map<String, Object> body) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        boolean remove = Boolean.TRUE.equals(body.get("remove"));
        enforce(tenantId, userId, userGroups, resolved.task(),
                remove ? "task.identitylink.delete"
                        : "task.identitylink.create");
        String person = required(body, "userId");
        String type = body.get("type") == null
                ? IdentityLinkType.PARTICIPANT
                : String.valueOf(body.get("type"));
        if (!type.equals(IdentityLinkType.PARTICIPANT)
                && !type.equals(IdentityLinkType.CANDIDATE)) {
            throw new WorkException(ErrorCodes.TASK_INVALID, 400,
                    "Identity link type must be participant or candidate");
        }
        withAuthenticatedUser(userId, () -> {
            if (resolved.cmmn()) {
                if (remove) {
                    cmmnTaskService.deleteUserIdentityLink(taskId, person, type);
                } else {
                    cmmnTaskService.addUserIdentityLink(taskId, person, type);
                }
            } else if (remove) {
                taskService.deleteUserIdentityLink(taskId, person, type);
            } else {
                taskService.addUserIdentityLink(taskId, person, type);
            }
        });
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
        item.put("state", "open");
        item.put("definitionKey", task.getTaskDefinitionKey());
        item.put("caseInstanceId", task.getScopeId());
        item.put("name", task.getName());
        item.put("description", task.getDescription());
        item.put("assignee", task.getAssignee());
        item.put("candidateUsers", candidates.users());
        item.put("candidateGroups", candidates.groups());
        item.put("createTime", iso(task.getCreateTime()));
        item.put("dueDate", iso(task.getDueDate()));
        item.put("overdue", task.getDueDate() != null
                && task.getDueDate().before(new Date()));
        item.put("endTime", null);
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
        item.putAll(breadcrumb(task.getProcessInstanceId(),
                task.getScopeId(), task.getParentTaskId()));
        return item;
    }

    private Map<String, Object> toHistoricView(HistoricTaskInstance task) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("taskId", task.getId());
        item.put("id", task.getId());
        item.put("status", "completed");
        item.put("state", "completed");
        item.put("definitionKey", task.getTaskDefinitionKey());
        item.put("caseInstanceId", task.getScopeId());
        item.put("name", task.getName());
        item.put("description", task.getDescription());
        item.put("assignee", task.getAssignee());
        item.put("candidateUsers", List.of());
        item.put("candidateGroups", List.of());
        item.put("createTime", iso(task.getStartTime()));
        item.put("dueDate", iso(task.getDueDate()));
        item.put("overdue", false);
        item.put("endTime", iso(task.getEndTime()));
        item.put("completedBy", task.getCompletedBy());
        item.put("priority", task.getPriority());
        item.put("owner", task.getOwner());
        item.put("parentTaskId", task.getParentTaskId());
        item.put("delegationState", null);
        item.put("cmmn", task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null);
        item.put("processInstanceId", task.getProcessInstanceId());
        item.put("formKey", task.getFormKey());
        item.put("sla", null);
        item.putAll(breadcrumb(task.getProcessInstanceId(),
                task.getScopeId(), task.getParentTaskId()));
        return item;
    }

    /**
     * Breadcrumb root/parent labels [observed-demo]: root case or
     * process name, parent process/task name when nested. Names only
     * (no raw ids in the UI); lookup failures degrade to null labels.
     */
    private Map<String, Object> breadcrumb(String processInstanceId,
                                           String scopeId,
                                           String parentTaskId) {
        Map<String, Object> crumb = new LinkedHashMap<>();
        String rootName = null;
        String rootKind = null;
        String parentName = null;
        try {
            if (scopeId != null) {
                var ci = cmmnRuntimeService.createCaseInstanceQuery()
                        .caseInstanceId(scopeId).singleResult();
                if (ci != null) {
                    rootKind = "case";
                    rootName = ci.getName() != null ? ci.getName()
                            : ci.getCaseDefinitionName();
                }
            }
            if (processInstanceId != null) {
                var pi = runtimeService.createProcessInstanceQuery()
                        .processInstanceId(processInstanceId).singleResult();
                if (pi != null) {
                    String processName = pi.getName() != null
                            ? pi.getName() : pi.getProcessDefinitionName();
                    if (rootName == null) {
                        rootKind = "process";
                        rootName = processName;
                    } else {
                        parentName = processName;
                    }
                    if (rootKind != null && rootKind.equals("process")
                            && pi.getSuperExecutionId() != null) {
                        parentName = processName;
                    }
                }
            }
            if (parentTaskId != null) {
                Task parent = taskService.createTaskQuery()
                        .taskId(parentTaskId).singleResult();
                if (parent != null) {
                    parentName = parent.getName();
                } else {
                    HistoricTaskInstance historicParent = historyService
                            .createHistoricTaskInstanceQuery()
                            .taskId(parentTaskId).singleResult();
                    if (historicParent != null) {
                        parentName = historicParent.getName();
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Breadcrumb is presentation only.
        }
        crumb.put("rootName", rootName);
        crumb.put("rootKind", rootKind);
        crumb.put("parentName", parentName);
        return crumb;
    }

    private SlaSummaryView slaView(Task task) {
        SlaInstanceEntity instance = slaInstanceRepository
                .findFirstByTaskIdOrderByIdDesc(task.getId())
                .or(() -> slaInstanceRepository
                        .findFirstByScopeTypeAndScopeIdOrderByIdDesc(ScopeTypes.TASK, task.getId()))
                .orElse(null);
        return instance == null ? null : slaSummaryService.summarize(instance);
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
