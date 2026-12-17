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
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.security.abac.AbacResourceService;
import com.example.spike.form.application.FormTaskService;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.work.domain.ErrorCodes;
import com.example.spike.work.domain.ProblemIds;
import com.example.spike.work.domain.WorkDefaults;
import com.example.spike.work.domain.WorkException;
import org.flowable.cmmn.api.CmmnTaskService;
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

    public WorkTaskService(TaskService taskService, CmmnTaskService cmmnTaskService,
                           FormTaskService formTaskService,
                           SlaInstanceRepository slaInstanceRepository,
                           CanonicalMembershipService membership,
                           AssignmentTargetService assignmentTargets,
                           SecurityPolicyService securityPolicies,
                           AbacResourceService abacResources) {
        this.taskService = taskService;
        this.cmmnTaskService = cmmnTaskService;
        this.formTaskService = formTaskService;
        this.slaInstanceRepository = slaInstanceRepository;
        this.membership = membership;
        this.assignmentTargets = assignmentTargets;
        this.securityPolicies = securityPolicies;
        this.abacResources = abacResources;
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
        for (Task task : tasks) {
            Candidates candidates = candidates(task);
            if (mine && !isMine(task, candidates, userId, userGroups)) {
                continue;
            }
            // ABAC view: tasks whose definition policy denies view are
            // hidden from the inbox (no policy = unrestricted).
            var resource = resource(tenant, task);
            if (!resource.policyKeys().isEmpty()
                    && !securityPolicies.allows(tenant, userId, userGroups,
                            resource.policyKeys(), "view", resource)) {
                continue;
            }
            items.add(toView(task, candidates));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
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
            securityPolicies.enforce(effectiveTenant(tenantId), userId,
                    userGroups, resource.policyKeys(), "assign", resource);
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
        ResolvedTask claimed = resolve(tenantId, taskId);
        return toView(claimed.task(), claimed.candidates());
    }

    /** Task comments (ABAC view to read, comment to add). */
    public Map<String, Object> comments(String tenantId, String userId,
                                        Set<String> userGroups,
                                        String taskId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(), "view");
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
        enforce(tenantId, userId, userGroups, resolved.task(), "comment");
        var comment = taskService.addComment(taskId,
                resolved.task().getProcessInstanceId(), message.trim());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", comment.getId());
        item.put("userId", userId);
        item.put("message", message.trim());
        item.put("time", iso(comment.getTime()));
        return item;
    }

    /** Task documents/attachments (ABAC view to read, document to add). */
    public Map<String, Object> documents(String tenantId, String userId,
                                         Set<String> userGroups,
                                         String taskId) {
        ResolvedTask resolved = resolve(tenantId, taskId);
        enforce(tenantId, userId, userGroups, resolved.task(), "view");
        List<Map<String, Object>> items = taskService
                .getTaskAttachments(taskId).stream().map(attachment -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", attachment.getId());
                    item.put("name", attachment.getName());
                    item.put("description", attachment.getDescription());
                    item.put("type", attachment.getType());
                    item.put("url", attachment.getUrl());
                    item.put("userId", attachment.getUserId());
                    item.put("time", iso(attachment.getTime()));
                    return item;
                }).toList();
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
        enforce(tenantId, userId, userGroups, resolved.task(), "document");
        String type = contentType == null || contentType.isBlank()
                ? "application/octet-stream" : contentType.trim();
        var attachment = contentBase64 != null && !contentBase64.isBlank()
                ? taskService.createAttachment(type, taskId,
                        resolved.task().getProcessInstanceId(), name.trim(),
                        description,
                        new java.io.ByteArrayInputStream(
                                java.util.Base64.getDecoder()
                                        .decode(contentBase64.trim())))
                : taskService.createAttachment(type, taskId,
                        resolved.task().getProcessInstanceId(), name.trim(),
                        description, url);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", attachment.getId());
        item.put("name", attachment.getName());
        item.put("description", attachment.getDescription());
        item.put("type", attachment.getType());
        item.put("url", attachment.getUrl());
        item.put("userId", userId);
        item.put("time", iso(attachment.getTime()));
        return item;
    }

    private void enforce(String tenantId, String userId,
                         Set<String> userGroups, Task task, String action) {
        String tenant = effectiveTenant(tenantId);
        Set<String> groups = effectiveGroups(tenant, userId, userGroups);
        var resource = resource(tenant, task);
        if (!resource.policyKeys().isEmpty()) {
            securityPolicies.enforce(tenant, userId, groups,
                    resource.policyKeys(), action, resource);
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
