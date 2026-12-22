package com.example.spike.sla.engine;

import java.time.Instant;
import java.util.Date;
import java.util.List;

import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import jakarta.annotation.PostConstruct;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.task.api.Task;
import org.flowable.cmmn.api.runtime.CaseInstance;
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
 * Hooks SLA lifecycle into CMMN human-task and case events (SLA-02/SLA-09).
 */
@Component
public class SlaCmmnEventListener implements FlowableEventListener {

    private static final Logger log = LoggerFactory.getLogger(SlaCmmnEventListener.class);

    private final CmmnEngineConfiguration cmmnEngineConfiguration;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final SlaRuntimeService runtimeService;

    public SlaCmmnEventListener(CmmnEngineConfiguration cmmnEngineConfiguration,
                                CmmnRepositoryService cmmnRepositoryService,
                                SlaRuntimeService runtimeService) {
        this.cmmnEngineConfiguration = cmmnEngineConfiguration;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.runtimeService = runtimeService;
    }

    @PostConstruct
    public void register() {
        cmmnEngineConfiguration.getEventDispatcher().addEventListener(this,
                FlowableEngineEventType.TASK_CREATED,
                FlowableEngineEventType.TASK_ASSIGNED,
                FlowableEngineEventType.TASK_COMPLETED,
                FlowableEngineEventType.CASE_STARTED,
                FlowableEngineEventType.CASE_ENDED);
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
                    completeAfterCommit(ScopeTypes.TASK, task.getId(), task.getAssignee());
                }
                case CASE_STARTED -> onCaseStarted((CaseInstance) entity);
                case CASE_ENDED -> {
                    if (entity instanceof CaseInstance caseInstance) {
                        completeAfterCommit(ScopeTypes.CASE, caseInstance.getId(), null);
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
                        task.getId(), null, task.getScopeId(), task.getAssignee(), createdAt));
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
                                : caseInstance.getStartTime().toInstant()));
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

    /** SLA completion only after the engine transaction commits. */
    private void completeAfterCommit(String scopeType, String scopeId,
            String actor) {
        AfterCommit.run(() -> {
            try {
                runtimeService.onScopeCompleted(scopeType, scopeId, actor);
            } catch (Exception e) {
                log.error("SLA completion failed for {} {}: {}",
                        scopeType, scopeId, e.getMessage(), e);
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
