package com.example.spike.notification.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.example.spike.assignment.application.AuthorityEnforcementService;
import com.example.spike.notification.domain.ErrorCodes;
import com.example.spike.notification.domain.NotificationDefaults;
import com.example.spike.notification.domain.NotificationException;
import com.example.spike.notification.infrastructure.persistence.ApprovalLinkEntity;
import com.example.spike.notification.infrastructure.persistence.ApprovalLinkRepository;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single-use approval links (Lifecycle P3): an approver opens the link from
 * email/mobile and approves or rejects without a login. The raw token is a
 * 256-bit random value returned once at creation; only its SHA-256 hash is
 * stored. Acting on a used or expired link is 410 Gone; the status view
 * exposes nothing beyond state, expiry and the outcome choices. Completing
 * sets the {@code outcome} variable (approve/reject) the approval entry
 * criteria read, plus {@code approved} as a boolean.
 */
@Service
public class ApprovalLinkService {

    /** Creation result: the only place the raw token ever appears. */
    public record CreatedLink(String token, String url, String taskId,
                              List<String> outcomeChoices, String expiresAt) {
    }

    /** Public status view: no task/case data, only link state. */
    public record LinkStatus(String status, List<String> outcomeChoices,
                             String expiresAt) {
    }

    public record ActionResult(String status, String outcome) {
    }

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_USED = "USED";
    public static final String STATUS_EXPIRED = "EXPIRED";

    private static final String ENGINE_CMMN = "cmmn";
    private static final String ENGINE_BPMN = "bpmn";
    private static final String OUTCOME_APPROVE = "approve";

    private final ApprovalLinkRepository repository;
    private final NotificationProperties properties;
    private final CmmnTaskService cmmnTaskService;
    private final TaskService taskService;
    private final AuthorityEnforcementService authorityEnforcement;
    private final SecureRandom secureRandom = new SecureRandom();

    public ApprovalLinkService(ApprovalLinkRepository repository,
                               NotificationProperties properties,
                               CmmnTaskService cmmnTaskService,
                               TaskService taskService,
                               AuthorityEnforcementService authorityEnforcement) {
        this.repository = repository;
        this.properties = properties;
        this.cmmnTaskService = cmmnTaskService;
        this.taskService = taskService;
        this.authorityEnforcement = authorityEnforcement;
    }

    /**
     * Creates a link for a task in the caller's tenant. Another tenant's
     * (or a missing) task reads as 404.
     */
    @Transactional
    public CreatedLink create(String tenantId, String userId, String taskId,
                              Integer ttlMinutes, List<String> outcomeChoices) {
        if (taskId == null || taskId.isBlank()) {
            throw new NotificationException(ErrorCodes.VALIDATION_FAILED, 400,
                    "taskId is required");
        }
        Task cmmnTask = cmmnTaskService.createTaskQuery().taskId(taskId)
                .singleResult();
        Task bpmnTask = cmmnTask == null
                ? taskService.createTaskQuery().taskId(taskId).singleResult()
                : null;
        Task task = cmmnTask != null ? cmmnTask : bpmnTask;
        if (task == null || !tenantMatches(tenantId, task.getTenantId())) {
            throw new NotificationException(ErrorCodes.TASK_NOT_FOUND, 404,
                    "No task '" + taskId + "' in this tenant");
        }
        int ttl = ttlMinutes == null
                ? NotificationDefaults.DEFAULT_APPROVAL_TTL_MINUTES
                : Math.max(1, Math.min(ttlMinutes,
                        NotificationDefaults.MAX_APPROVAL_TTL_MINUTES));
        List<String> choices = outcomeChoices == null || outcomeChoices.isEmpty()
                ? List.of(NotificationDefaults.DEFAULT_OUTCOMES.split(","))
                : outcomeChoices.stream().map(String::trim)
                        .filter(choice -> !choice.isEmpty()).toList();
        if (choices.isEmpty()) {
            throw new NotificationException(ErrorCodes.VALIDATION_FAILED, 400,
                    "outcomeChoices must not be empty");
        }
        String token = newToken();
        Instant now = Instant.now();
        Instant expiresAt = now.plus(Duration.ofMinutes(ttl));
        repository.save(new ApprovalLinkEntity(sha256(token), tenantId, taskId,
                cmmnTask != null ? ENGINE_CMMN : ENGINE_BPMN,
                task.getScopeId(), task.getProcessInstanceId(),
                String.join(",", choices), expiresAt, now, userId));
        return new CreatedLink(token, url(token), taskId, choices,
                expiresAt.toString());
    }

    /** Public status: PENDING, USED or EXPIRED, nothing sensitive. */
    @Transactional(readOnly = true)
    public LinkStatus status(String token) {
        ApprovalLinkEntity link = requireLink(token);
        return new LinkStatus(statusOf(link), choices(link),
                link.getExpiresAt().toString());
    }

    /**
     * Public action: completes the task with the chosen outcome exactly
     * once. Used/expired links and already-completed tasks are 410.
     */
    @Transactional
    public ActionResult act(String token, String outcome) {
        ApprovalLinkEntity link = requireLink(token);
        if (!STATUS_PENDING.equals(statusOf(link))) {
            throw new NotificationException(ErrorCodes.APPROVAL_LINK_GONE, 410,
                    "Approval link is " + statusOf(link).toLowerCase());
        }
        String chosen = outcome == null ? "" : outcome.trim();
        if (!choices(link).contains(chosen)) {
            throw new NotificationException(ErrorCodes.OUTCOME_NOT_ALLOWED,
                    400, "Outcome '" + chosen + "' is not one of "
                            + choices(link));
        }
        Map<String, Object> variables = Map.of(
                "outcome", chosen,
                "approved", OUTCOME_APPROVE.equals(chosen));
        // Authority-enforced tasks stay enforced on the link path: the
        // link creator is the completer identity (fail closed, 403).
        Task linkTask = ENGINE_CMMN.equals(link.getTaskEngine())
                ? cmmnTaskService.createTaskQuery().taskId(link.getTaskId())
                        .singleResult()
                : taskService.createTaskQuery().taskId(link.getTaskId())
                        .singleResult();
        if (linkTask != null) {
            authorityEnforcement.enforceComplete(link.getTenantId(), linkTask,
                    ENGINE_CMMN.equals(link.getTaskEngine()), link.getCreatedBy(),
                    variables);
        }
        try {
            if (ENGINE_CMMN.equals(link.getTaskEngine())) {
                cmmnTaskService.complete(link.getTaskId(), variables);
            } else {
                taskService.complete(link.getTaskId(), variables);
            }
        } catch (RuntimeException e) {
            // Task already completed/claimed away elsewhere: the link can
            // no longer act, which is Gone, not a server error.
            throw new NotificationException(ErrorCodes.APPROVAL_LINK_GONE, 410,
                    "Task is no longer completable: " + e.getMessage());
        }
        link.markUsed(chosen, Instant.now());
        repository.save(link);
        return new ActionResult(STATUS_USED, chosen);
    }

    private ApprovalLinkEntity requireLink(String token) {
        if (token == null || token.isBlank()) {
            throw new NotificationException(
                    ErrorCodes.APPROVAL_LINK_NOT_FOUND, 404,
                    "Approval link not found");
        }
        return repository.findByTokenHash(sha256(token.trim()))
                .orElseThrow(() -> new NotificationException(
                        ErrorCodes.APPROVAL_LINK_NOT_FOUND, 404,
                        "Approval link not found"));
    }

    private String statusOf(ApprovalLinkEntity link) {
        if (link.getUsedAt() != null) {
            return STATUS_USED;
        }
        return Instant.now().isAfter(link.getExpiresAt())
                ? STATUS_EXPIRED : STATUS_PENDING;
    }

    private List<String> choices(ApprovalLinkEntity link) {
        return List.of(link.getOutcomeChoices().split(","));
    }

    private boolean tenantMatches(String tenantId, String taskTenantId) {
        // CMMN cases deploy under the explicit tenant (incl. "default");
        // BPMN processes use a blank engine tenant for the default tenant.
        if (NotificationDefaults.DEFAULT_TENANT.equals(tenantId)) {
            return taskTenantId == null || taskTenantId.isBlank()
                    || NotificationDefaults.DEFAULT_TENANT.equals(taskTenantId);
        }
        return tenantId.equals(taskTenantId);
    }

    private String url(String token) {
        String path = "/api/notifications/approval-links/" + token;
        String base = properties.getApprovalBaseUrl();
        if (base == null || base.isBlank()) {
            return path;
        }
        return base.replaceAll("/+$", "") + path;
    }

    private String newToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
