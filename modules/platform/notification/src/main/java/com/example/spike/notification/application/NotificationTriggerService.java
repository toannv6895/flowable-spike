package com.example.spike.notification.application;

import com.example.spike.notification.api.NotificationRuntime;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.notification.application.NotificationDefinitionService.NotificationModel;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.task.api.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Lifecycle hooks for notification models: engine listeners schedule
 * a trigger after the engine transaction commits (same contract as
 * the search index), so variables/identity links are final and a
 * notification failure never rolls back process execution. The
 * trigger runs on a bounded executor submitted from afterCommit,
 * not synchronously in afterCommit: synchronous REQUIRES_NEW there
 * held a second pool connection next to the committed caller
 * connection and self-deadlocked the pool at pool-size concurrency
 * (prod-blocker 2026-12-23). The queue row therefore appears
 * shortly after the originating request returns, not inside it. A model
 * applies to an instance when the instance carries a
 * {@code notificationKey}/{@code notificationKeys} variable [own] or
 * the model declares {@code links:[{scopeType,definitionKey}]}
 * matching the instance definition [own shape for the observed
 * element/root/app link tiers]. Unlinked models never fire.
 */
@Service
public class NotificationTriggerService {

    private static final Logger log =
            LoggerFactory.getLogger(NotificationTriggerService.class);

    /** Facts captured at engine-event time (task may be gone later). */
    public record Snapshot(String tenant, String event,
                           String processInstanceId, String caseInstanceId,
                           String taskId, String taskAssignee,
                           String taskOwner, String definitionId) {
    }

    private final NotificationDefinitionService definitions;
    private final NotificationRuntimeService runtime;
    private final RuntimeService bpmnRuntime;
    private final RepositoryService bpmnRepository;
    private final HistoryService bpmnHistory;
    private final TaskService bpmnTasks;
    private final org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntime;
    private final CmmnRepositoryService cmmnRepository;
    private final CmmnHistoryService cmmnHistory;
    private final CmmnTaskService cmmnTasks;
    private final org.springframework.transaction.support
            .TransactionTemplate triggerTx;

    /**
     * Bounded executor for after-commit work (prod-blocker
     * 2026-12-23): running it synchronously in afterCommit opened a
     * REQUIRES_NEW transaction while the committed caller connection
     * was still checked out (it returns to the pool only after the
     * afterCommit synchronizations run), so at pool-size concurrency
     * every request held one connection and waited for a second.
     * Submitting to this executor releases the caller connection
     * first. The queue is unbounded and submission never runs
     * inline (ADR-0004): a bounded queue with CallerRuns
     * reintroduces the inline second-connection wait once
     * sustained concurrency fills it, because the executor
     * threads are themselves starved of pool connections by the
     * request threads holding theirs in afterCommit. Queued
     * triggers drain as the pool frees; nothing is dropped.
     */
    private final java.util.concurrent.ThreadPoolExecutor afterCommitExecutor =
            new java.util.concurrent.ThreadPoolExecutor(4, 4, 60,
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(),
                    runnable -> {
                        Thread thread = new Thread(runnable,
                                "notification-after-commit");
                        thread.setDaemon(true);
                        return thread;
                    });

    @jakarta.annotation.PreDestroy
    void shutdownAfterCommitExecutor() {
        // Drain queued triggers on graceful shutdown instead of
        // dropping notification queue rows that were already
        // committed to by the originating transaction.
        afterCommitExecutor.shutdown();
        try {
            afterCommitExecutor.awaitTermination(10,
                    java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }


    public NotificationTriggerService(
            NotificationDefinitionService definitions,
            NotificationRuntimeService runtime,
            RuntimeService bpmnRuntime,
            RepositoryService bpmnRepository,
            HistoryService bpmnHistory,
            TaskService bpmnTasks,
            org.flowable.cmmn.api.CmmnRuntimeService cmmnRuntime,
            CmmnRepositoryService cmmnRepository,
            CmmnHistoryService cmmnHistory,
            CmmnTaskService cmmnTasks,
            org.springframework.transaction.PlatformTransactionManager
                    transactionManager) {
        this.definitions = definitions;
        this.runtime = runtime;
        this.bpmnRuntime = bpmnRuntime;
        this.bpmnRepository = bpmnRepository;
        this.bpmnHistory = bpmnHistory;
        this.bpmnTasks = bpmnTasks;
        this.cmmnRuntime = cmmnRuntime;
        this.cmmnRepository = cmmnRepository;
        this.cmmnHistory = cmmnHistory;
        this.cmmnTasks = cmmnTasks;
        // After-commit trigger must not join the just-committed engine
        // transaction (queue writes would be lost): always a fresh tx,
        // same contract as the search index refresh.
        this.triggerTx = new org.springframework.transaction.support
                .TransactionTemplate(transactionManager);
        this.triggerTx.setPropagationBehavior(
                org.springframework.transaction.TransactionDefinition
                        .PROPAGATION_REQUIRES_NEW);
    }

    /** Runs the trigger after commit, on the after-commit executor. */
    public void schedule(Snapshot snapshot) {
        Runnable trigger = () -> {
            try {
                triggerTx.executeWithoutResult(
                        status -> trigger(snapshot));
            } catch (RuntimeException e) {
                if (!isIntegrityViolation(e)) {
                    log.error("Notification trigger {} failed: {}",
                            snapshot.event(), e.getMessage(), e);
                    return;
                }
                // Integrator QA 2026-12-23: the first triggers for
                // a tenant race the check-then-insert notification
                // seed (listModels/findModel ensureSeed) on this
                // executor; the loser rolled back its whole trigger
                // transaction and the notification was lost (6
                // failures in one 44-test run). The seed row exists
                // by now and the rolled-back transaction committed
                // nothing, so one retry is safe and idempotent.
                try {
                    triggerTx.executeWithoutResult(
                            status -> trigger(snapshot));
                    log.warn("Notification trigger {} recovered on "
                            + "retry after integrity violation",
                            snapshot.event());
                } catch (RuntimeException retryError) {
                    log.error("Notification trigger {} failed after "
                            + "retry: {}", snapshot.event(),
                            retryError.getMessage(), retryError);
                }
            }
        };
        if (TransactionSynchronizationManager
                .isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            afterCommitExecutor.execute(trigger);
                        }
                    });
        } else {
            trigger.run();
        }
    }

    private static boolean isIntegrityViolation(Throwable error) {
        for (Throwable cause = error; cause != null;
                cause = cause.getCause()) {
            if (cause instanceof org.springframework.dao
                    .DataIntegrityViolationException
                    || cause.getClass().getSimpleName()
                            .contains("ConstraintViolation")) {
                return true;
            }
        }
        return false;
    }

    void trigger(Snapshot snapshot) {
        boolean cmmn = snapshot.caseInstanceId() != null;
        String tenant = snapshot.tenant() == null
                || snapshot.tenant().isBlank()
                ? "default" : snapshot.tenant();
        Map<String, Object> variables = variables(snapshot, cmmn);
        String definitionKey = definitionKey(snapshot, cmmn);
        List<String> modelKeys = linkedModels(tenant, cmmn,
                definitionKey, variables);
        if (modelKeys.isEmpty()) {
            return;
        }
        IdentityLinks links = identityLinks(snapshot, cmmn);
        String initiator = text(variables.get("initiator"));
        if (initiator == null) {
            initiator = startUser(snapshot, cmmn);
        }
        variables.putIfAbsent("event", snapshot.event());
        var context = NotificationRuntime.Context
                .builder(tenant, snapshot.event())
                .variables(variables)
                .taskAssignee(snapshot.taskAssignee())
                .taskOwner(snapshot.taskOwner())
                .candidateUsers(links.candidateUsers())
                .candidateGroups(links.candidateGroups())
                .participants(links.participants())
                .watchers(links.watchers())
                .initiator(initiator)
                .instanceOwner(text(variables.get("owner")))
                .instanceAssignee(text(variables.get("assignee")))
                .caseInstanceId(snapshot.caseInstanceId())
                .processInstanceId(snapshot.processInstanceId())
                .taskId(snapshot.taskId())
                .build();
        for (String modelKey : modelKeys) {
            try {
                runtime.trigger(tenant, modelKey, context);
            } catch (RuntimeException e) {
                log.error("Notification {} trigger {} failed: {}",
                        modelKey, snapshot.event(), e.getMessage());
            }
        }
    }

    private List<String> linkedModels(String tenant, boolean cmmn,
                                      String definitionKey,
                                      Map<String, Object> variables) {
        Set<String> keys = new LinkedHashSet<>();
        Object single = variables.get("notificationKey");
        if (single != null && !String.valueOf(single).isBlank()) {
            keys.add(String.valueOf(single).trim());
        }
        Object multiple = variables.get("notificationKeys");
        if (multiple instanceof Iterable<?> iterable) {
            iterable.forEach(value -> {
                if (value != null) {
                    keys.add(String.valueOf(value).trim());
                }
            });
        } else if (multiple != null) {
            for (String part : String.valueOf(multiple).split(",")) {
                if (!part.isBlank()) {
                    keys.add(part.trim());
                }
            }
        }
        if (definitionKey != null) {
            for (NotificationModel model
                    : definitions.listModels(tenant)) {
                var links = model.content().get("links");
                if (links == null || !links.isArray()) {
                    continue;
                }
                for (var link : links) {
                    String scope = NotificationDefinitionService.text(
                            link, "scopeType");
                    String linkedKey =
                            NotificationDefinitionService.text(link,
                                    "definitionKey");
                    boolean scopeMatches = scope == null
                            || (cmmn
                            ? List.of("cmmn", "case").contains(scope)
                            : List.of("bpmn", "process").contains(scope));
                    if (scopeMatches
                            && definitionKey.equals(linkedKey)) {
                        keys.add(model.key());
                    }
                }
            }
        }
        // Only models that exist in this tenant fire.
        keys.removeIf(key -> definitions.findModel(tenant, key) == null);
        return List.copyOf(keys);
    }

    private Map<String, Object> variables(Snapshot snapshot,
                                          boolean cmmn) {
        Map<String, Object> variables = new LinkedHashMap<>();
        try {
            if (cmmn) {
                var instance = cmmnRuntime.createCaseInstanceQuery()
                        .caseInstanceId(snapshot.caseInstanceId())
                        .singleResult();
                if (instance != null) {
                    variables.putAll(cmmnRuntime.getVariables(
                            snapshot.caseInstanceId()));
                } else {
                    var historic = cmmnHistory
                            .createHistoricCaseInstanceQuery()
                            .caseInstanceId(snapshot.caseInstanceId())
                            .includeCaseVariables()
                            .singleResult();
                    if (historic != null) {
                        variables.putAll(historic.getCaseVariables());
                    }
                }
            } else if (snapshot.processInstanceId() != null) {
                ProcessInstance instance = bpmnRuntime
                        .createProcessInstanceQuery()
                        .processInstanceId(snapshot.processInstanceId())
                        .singleResult();
                if (instance != null) {
                    variables.putAll(bpmnRuntime.getVariables(
                            snapshot.processInstanceId()));
                } else {
                    HistoricProcessInstance historic = bpmnHistory
                            .createHistoricProcessInstanceQuery()
                            .processInstanceId(
                                    snapshot.processInstanceId())
                            .includeProcessVariables()
                            .singleResult();
                    if (historic != null) {
                        variables.putAll(
                                historic.getProcessVariables());
                    }
                }
            }
        } catch (RuntimeException e) {
            log.debug("Notification variables unavailable: {}",
                    e.getMessage());
        }
        return variables;
    }

    private String definitionKey(Snapshot snapshot, boolean cmmn) {
        try {
            if (snapshot.definitionId() != null) {
                if (cmmn) {
                    var definition = cmmnRepository
                            .getCaseDefinition(snapshot.definitionId());
                    return definition == null ? null
                            : definition.getKey();
                }
                var definition = bpmnRepository.getProcessDefinition(
                        snapshot.definitionId());
                return definition == null ? null : definition.getKey();
            }
        } catch (RuntimeException ignored) {
            // definition gone; variable link still applies
        }
        return null;
    }

    private String startUser(Snapshot snapshot, boolean cmmn) {
        try {
            if (cmmn) {
                HistoricCaseInstance historic = cmmnHistory
                        .createHistoricCaseInstanceQuery()
                        .caseInstanceId(snapshot.caseInstanceId())
                        .singleResult();
                return historic == null ? null
                        : historic.getStartUserId();
            }
            if (snapshot.processInstanceId() != null) {
                HistoricProcessInstance historic = bpmnHistory
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(snapshot.processInstanceId())
                        .singleResult();
                return historic == null ? null
                        : historic.getStartUserId();
            }
        } catch (RuntimeException ignored) {
            // best effort
        }
        return null;
    }

    private record IdentityLinks(List<String> candidateUsers,
                                 List<String> candidateGroups,
                                 List<String> participants,
                                 List<String> watchers) {
    }

    private IdentityLinks identityLinks(Snapshot snapshot, boolean cmmn) {
        List<String> candidateUsers = new ArrayList<>();
        List<String> candidateGroups = new ArrayList<>();
        List<String> participants = new ArrayList<>();
        List<String> watchers = new ArrayList<>();
        if (snapshot.taskId() == null) {
            return new IdentityLinks(candidateUsers, candidateGroups,
                    participants, watchers);
        }
        try {
            Task task = cmmn
                    ? cmmnTasks.createTaskQuery()
                            .taskId(snapshot.taskId()).singleResult()
                    : bpmnTasks.createTaskQuery()
                            .taskId(snapshot.taskId()).singleResult();
            if (task == null) {
                // Completed task: identity links are gone with it
                // (partial, recorded in the status doc).
                return new IdentityLinks(candidateUsers, candidateGroups,
                        participants, watchers);
            }
            List<IdentityLink> links = cmmn
                    ? cmmnTasks.getIdentityLinksForTask(snapshot.taskId())
                    : bpmnTasks.getIdentityLinksForTask(snapshot.taskId());
            for (IdentityLink link : links) {
                switch (String.valueOf(link.getType())) {
                    case "candidate" -> {
                        if (link.getUserId() != null) {
                            candidateUsers.add(link.getUserId());
                        }
                        if (link.getGroupId() != null) {
                            candidateGroups.add(link.getGroupId());
                        }
                    }
                    case "participant" -> {
                        if (link.getUserId() != null) {
                            participants.add(link.getUserId());
                        }
                    }
                    case "watcher" -> {
                        if (link.getUserId() != null) {
                            watchers.add(link.getUserId());
                        }
                    }
                    default -> {
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // best effort recipient data
        }
        return new IdentityLinks(candidateUsers, candidateGroups,
                participants, watchers);
    }

    private String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
