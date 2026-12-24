package com.example.spike.sla.engine;

import java.time.Instant;
import java.util.Date;
import java.util.List;

import com.example.spike.sla.application.SlaPendingSignalService;
import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import jakarta.annotation.PostConstruct;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.task.api.Task;
import org.flowable.cmmn.api.event.FlowableCaseEndedEvent;
import org.flowable.cmmn.api.event.FlowableCaseStageEndedEvent;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.api.runtime.PlanItemInstance;
import org.flowable.cmmn.engine.CmmnEngineConfiguration;
import org.flowable.cmmn.model.Case;
import org.flowable.cmmn.model.CmmnModel;
import org.flowable.cmmn.model.HumanTask;
import org.flowable.cmmn.model.PlanItemDefinition;
import org.flowable.cmmn.model.Stage;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.task.service.delegate.DelegateTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Hooks SLA lifecycle into CMMN human-task, stage and case events
 * (SLA-02/SLA-09, AG-1 multilevel wiring): CASE_STARTED opens the
 * CASE clock, STAGE_STARTED/ENDED the STAGE clock (scopeKey = stage
 * definition id, so re-entering a stage opens the next run),
 * human-task create/complete the TASK clock, CASE_ENDED closes
 * every clock still active for the case. A clock is opened only
 * where the model carries an {@code sla:reference}; the runtime
 * service derives goal/deadline from that definition.
 */
@Component
public class SlaCmmnEventListener implements FlowableEventListener {

    private static final Logger log = LoggerFactory.getLogger(SlaCmmnEventListener.class);

    private final CmmnEngineConfiguration cmmnEngineConfiguration;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final SlaRuntimeService runtimeService;
    private final SlaPendingSignalService pendingSignals;

    public SlaCmmnEventListener(CmmnEngineConfiguration cmmnEngineConfiguration,
                                CmmnRepositoryService cmmnRepositoryService,
                                SlaRuntimeService runtimeService,
                                SlaPendingSignalService pendingSignals) {
        this.cmmnEngineConfiguration = cmmnEngineConfiguration;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.runtimeService = runtimeService;
        this.pendingSignals = pendingSignals;
    }

    @PostConstruct
    public void register() {
        cmmnEngineConfiguration.getEventDispatcher().addEventListener(this,
                FlowableEngineEventType.TASK_CREATED,
                FlowableEngineEventType.TASK_ASSIGNED,
                FlowableEngineEventType.TASK_COMPLETED,
                FlowableEngineEventType.CASE_STARTED,
                FlowableEngineEventType.CASE_ENDED,
                FlowableEngineEventType.STAGE_STARTED,
                FlowableEngineEventType.STAGE_ENDED);
    }

    @Override
    public void onEvent(FlowableEvent event) {
        try {
            if (!(event instanceof FlowableEntityEvent entityEvent)) {
                return;
            }
            Object entity = entityEvent.getEntity();
            switch ((FlowableEngineEventType) event.getType()) {
                case TASK_CREATED -> onTaskCreated((DelegateTask) entity);
                case TASK_ASSIGNED -> {
                    DelegateTask task = (DelegateTask) entity;
                    runtimeService.onAssignment(task.getId(), task.getAssignee());
                }
                case TASK_COMPLETED -> {
                    DelegateTask task = (DelegateTask) entity;
                    completeAfterCommit(task.getTenantId(), ScopeTypes.TASK,
                            task.getId(), task.getAssignee());
                }
                case CASE_STARTED -> onCaseStarted((CaseInstance) entity);
                case CASE_ENDED -> {
                    if (entity instanceof CaseInstance caseInstance) {
                        String outcome = event instanceof FlowableCaseEndedEvent ended
                                && FlowableCaseEndedEvent.ENDING_STATE_TERMINATED
                                        .equals(ended.getEndingState())
                                ? MlConstants.STATE_CANCELLED
                                : MlConstants.STATE_COMPLETED;
                        completeAfterCommit(caseInstance.getTenantId(),
                                ScopeTypes.CASE, caseInstance.getId(), null,
                                MlConstants.LEVEL_CASE, caseInstance.getId(),
                                "case:" + caseInstance.getId(), outcome);
                    }
                }
                case STAGE_STARTED -> {
                    if (entity instanceof PlanItemInstance stage) {
                        onStageStarted(stage);
                    }
                }
                case STAGE_ENDED -> {
                    if (entity instanceof PlanItemInstance stage) {
                        String outcome = event instanceof FlowableCaseStageEndedEvent ended
                                && FlowableCaseStageEndedEvent.ENDING_STATE_TERMINATED
                                        .equals(ended.getEndingState())
                                ? MlConstants.STATE_CANCELLED
                                : MlConstants.STATE_COMPLETED;
                        completeAfterCommit(stage.getTenantId(),
                                SlaRuntimeService.SCOPE_STAGE, stage.getId(),
                                stage.getCompletedBy(), MlConstants.LEVEL_STAGE,
                                stage.getCaseInstanceId(),
                                stage.getPlanItemDefinitionId(), outcome);
                    }
                }
                default -> { /* not subscribed */ }
            }
        } catch (Exception e) {
            log.error("SLA CMMN event handling failed for {}: {}", event.getType(), e.getMessage(), e);
        }
    }

    private void onTaskCreated(DelegateTask delegateTask) {
        Task task = (Task) delegateTask;
        if (task.getScopeDefinitionId() == null || task.getTaskDefinitionKey() == null) {
            return;
        }
        CmmnModel model = cmmnRepositoryService.getCmmnModel(task.getScopeDefinitionId());
        if (model == null || model.getPrimaryCase() == null) {
            return;
        }
        HumanTask humanTask = findHumanTask(model.getPrimaryCase().getPlanModel(), task.getTaskDefinitionKey());
        if (humanTask == null) {
            return;
        }
        SlaReference reference = SlaReference.fromCmmn(humanTask.getExtensionElements());
        if (reference == null || reference.key() == null) {
            return;
        }
        Instant createdAt = task.getCreateTime() == null ? Instant.now() : task.getCreateTime().toInstant();
        SlaInstanceEntity instance = runtimeService.createInstance(reference.key(), reference.version(),
                new SlaRuntimeService.ScopeBinding(task.getTenantId(), ScopeTypes.TASK, task.getId(),
                        task.getId(), null, task.getScopeId(), task.getAssignee(), createdAt,
                        MlConstants.LEVEL_TASK,
                        task.getScopeId() != null ? task.getScopeId() : task.getId(),
                        "task:" + task.getId()));
        if (instance.getCompletionDue() != null) {
            task.setDueDate(Date.from(instance.getCompletionDue()));
        }
    }

    private void onCaseStarted(CaseInstance caseInstance) {
        CmmnModel model = cmmnRepositoryService.getCmmnModel(caseInstance.getCaseDefinitionId());
        if (model == null || model.getPrimaryCase() == null) {
            return;
        }
        Case caseModel = model.getPrimaryCase();
        SlaReference reference = SlaReference.fromCmmn(caseModel.getExtensionElements());
        if (reference == null || reference.key() == null) {
            return;
        }
        runtimeService.createInstance(reference.key(), reference.version(),
                new SlaRuntimeService.ScopeBinding(caseInstance.getTenantId(), ScopeTypes.CASE,
                        caseInstance.getId(), null, null, caseInstance.getId(),
                        caseInstance.getStartUserId(),
                        caseInstance.getStartTime() == null ? Instant.now()
                                : caseInstance.getStartTime().toInstant(),
                        MlConstants.LEVEL_CASE, caseInstance.getId(),
                        "case:" + caseInstance.getId()));
    }

    private void onStageStarted(PlanItemInstance stageInstance) {
        if (stageInstance.getCaseDefinitionId() == null
                || stageInstance.getPlanItemDefinitionId() == null) {
            return;
        }
        CmmnModel model = cmmnRepositoryService
                .getCmmnModel(stageInstance.getCaseDefinitionId());
        if (model == null || model.getPrimaryCase() == null) {
            return;
        }
        Stage stage = findStage(model.getPrimaryCase().getPlanModel(),
                stageInstance.getPlanItemDefinitionId());
        if (stage == null) {
            return;
        }
        SlaReference reference = SlaReference.fromCmmn(stage.getExtensionElements());
        if (reference == null || reference.key() == null) {
            return;
        }
        Instant enteredAt = stageInstance.getLastStartedTime() != null
                ? stageInstance.getLastStartedTime().toInstant()
                : stageInstance.getCreateTime() != null
                        ? stageInstance.getCreateTime().toInstant() : Instant.now();
        runtimeService.createInstance(reference.key(), reference.version(),
                new SlaRuntimeService.ScopeBinding(stageInstance.getTenantId(),
                        SlaRuntimeService.SCOPE_STAGE, stageInstance.getId(),
                        null, null, stageInstance.getCaseInstanceId(),
                        stageInstance.getAssignee() != null
                                ? stageInstance.getAssignee()
                                : stageInstance.getStartUserId(),
                        enteredAt, MlConstants.LEVEL_STAGE,
                        stageInstance.getCaseInstanceId(),
                        stageInstance.getPlanItemDefinitionId()));
    }

    private Stage findStage(Stage stage, String stageDefinitionId) {
        if (stage == null) {
            return null;
        }
        if (stageDefinitionId.equals(stage.getId())) {
            return stage;
        }
        List<PlanItemDefinition> definitions = stage.getPlanItemDefinitions();
        if (definitions != null) {
            for (PlanItemDefinition definition : definitions) {
                if (definition instanceof Stage subStage) {
                    Stage found = findStage(subStage, stageDefinitionId);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private HumanTask findHumanTask(Stage stage, String taskDefinitionKey) {
        if (stage == null) {
            return null;
        }
        List<PlanItemDefinition> definitions = stage.getPlanItemDefinitions();
        if (definitions != null) {
            for (PlanItemDefinition definition : definitions) {
                if (definition instanceof HumanTask humanTask
                        && taskDefinitionKey.equals(humanTask.getId())) {
                    return humanTask;
                }
                if (definition instanceof Stage subStage) {
                    HumanTask found = findHumanTask(subStage, taskDefinitionKey);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private void completeAfterCommit(String tenantId, String scopeType,
            String scopeId, String actor) {
        completeAfterCommit(tenantId, scopeType, scopeId, actor,
                null, null, null, null);
    }

    /**
     * SLA completion only after the engine transaction commits
     * (fast path, unchanged timing), backed by a pending-signal
     * row written synchronously inside that same transaction
     * (S5/F-5-2): rollback takes the row with it, commit without a
     * surviving fast path leaves the row for the sweeper. A
     * fast-path failure leaves the row PENDING instead of losing
     * the completion silently.
     */
    private void completeAfterCommit(String tenantId, String scopeType,
            String scopeId, String actor, String clockLevel,
            String clockSubjectId, String clockScopeKey, String clockOutcome) {
        String dedupeKey = pendingSignals.recordCompletion(tenantId,
                scopeType, scopeId, actor, clockLevel, clockSubjectId,
                clockScopeKey, clockOutcome);
        AfterCommit.run(() -> {
            SlaPendingSignalService.Claim claim = null;
            try {
                // Claim before the effect so a slow fast path and
                // a sweeper replay never close the same scope
                // concurrently; a lost claim means the other
                // executor owns (or already settled) the signal.
                claim = pendingSignals.claimFastPath(dedupeKey);
                if (!claim.mayExecute()) {
                    return;
                }
                runtimeService.onScopeCompleted(scopeType, scopeId, actor,
                        clockLevel, clockSubjectId, clockScopeKey, clockOutcome);
                pendingSignals.markDoneClaimed(claim);
            } catch (Exception e) {
                // Release so the AfterCommit retry (transient lock
                // failure) or the sweeper can claim again instead
                // of waiting out the lease.
                pendingSignals.releaseClaim(claim);
                // Rethrow so AfterCommit can retry transient lock
                // failures; on final failure the pending signal
                // stays PENDING for sweeper replay.
                log.error("SLA completion failed for {} {} (pending "
                        + "signal kept for sweeper replay): {}",
                        scopeType, scopeId, e.getMessage(), e);
                throw e instanceof RuntimeException runtime ? runtime
                        : new IllegalStateException(e);
            }
        });
    }

    @Override
    public boolean isFailOnException() {
        return false;
    }

    @Override
    public boolean isFireOnTransactionLifecycleEvent() {
        return false;
    }

    @Override
    public String getOnTransaction() {
        return null;
    }
}
