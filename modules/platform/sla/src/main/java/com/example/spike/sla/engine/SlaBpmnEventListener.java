package com.example.spike.sla.engine;

import java.time.Instant;
import java.util.Date;

import com.example.spike.sla.application.SlaPendingSignalService;
import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import jakarta.annotation.PostConstruct;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.Process;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.flowable.task.service.delegate.DelegateTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Hooks SLA lifecycle into BPMN task/process events without forking the
 * engine. SLA failures are logged and audited by the runtime service; they
 * do not break process execution (deploy-time validation is the gate).
 * AG-1 multilevel wiring: PROCESS_STARTED opens the PROCESS clock, a
 * user task carrying an {@code sla:reference} opens the STEP clock for
 * that task (overriding the PROCESS clock while it runs), task
 * completion closes the STEP clock and process end closes every clock
 * still active for the process instance.
 */
@Component
public class SlaBpmnEventListener implements FlowableEventListener {

    private static final Logger log = LoggerFactory.getLogger(SlaBpmnEventListener.class);

    private final ProcessEngineConfigurationImpl processEngineConfiguration;
    private final RepositoryService repositoryService;
    private final SlaRuntimeService runtimeService;
    private final SlaPendingSignalService pendingSignals;

    public SlaBpmnEventListener(ProcessEngineConfigurationImpl processEngineConfiguration,
                                RepositoryService repositoryService,
                                SlaRuntimeService runtimeService,
                                SlaPendingSignalService pendingSignals) {
        this.processEngineConfiguration = processEngineConfiguration;
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
        this.pendingSignals = pendingSignals;
    }

    @PostConstruct
    public void register() {
        processEngineConfiguration.getEventDispatcher().addEventListener(this,
                FlowableEngineEventType.TASK_CREATED,
                FlowableEngineEventType.TASK_ASSIGNED,
                FlowableEngineEventType.TASK_COMPLETED,
                FlowableEngineEventType.PROCESS_STARTED,
                FlowableEngineEventType.PROCESS_COMPLETED,
                FlowableEngineEventType.PROCESS_CANCELLED);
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
                case PROCESS_STARTED -> onProcessStarted((ProcessInstance) entity);
                case PROCESS_COMPLETED, PROCESS_CANCELLED -> {
                    String outcome = event.getType()
                            == FlowableEngineEventType.PROCESS_CANCELLED
                            ? MlConstants.STATE_CANCELLED
                            : MlConstants.STATE_COMPLETED;
                    String processInstanceId = entity instanceof ProcessInstance pi
                            ? pi.getProcessInstanceId()
                            : event instanceof FlowableEngineEvent engineEvent
                                    ? engineEvent.getProcessInstanceId() : null;
                    if (processInstanceId != null) {
                        String tenantId = entity instanceof ProcessInstance pi
                                ? pi.getTenantId() : null;
                        completeAfterCommit(tenantId, ScopeTypes.BPMN,
                                processInstanceId, null,
                                MlConstants.LEVEL_PROCESS, processInstanceId,
                                "process:" + processInstanceId, outcome);
                    }
                }
                default -> { /* not subscribed */ }
            }
        } catch (Exception e) {
            log.error("SLA BPMN event handling failed for {}: {}", event.getType(), e.getMessage(), e);
        }
    }

    private void onTaskCreated(DelegateTask task) {
        if (task.getProcessDefinitionId() == null || task.getTaskDefinitionKey() == null) {
            return;
        }
        BpmnModel model = repositoryService.getBpmnModel(task.getProcessDefinitionId());
        if (model == null) {
            return;
        }
        FlowElement element = model.getMainProcess().getFlowElement(task.getTaskDefinitionKey());
        if (element == null) {
            return;
        }
        SlaReference reference = SlaReference.fromBpmn(element.getExtensionElements());
        if (reference == null || reference.key() == null) {
            return;
        }
        Instant createdAt = task.getCreateTime() == null ? Instant.now() : task.getCreateTime().toInstant();
        SlaInstanceEntity instance = runtimeService.createInstance(reference.key(), reference.version(),
                new SlaRuntimeService.ScopeBinding(task.getTenantId(), ScopeTypes.TASK, task.getId(),
                        task.getId(), task.getProcessInstanceId(), ((Task) task).getScopeId(),
                        task.getAssignee(), createdAt,
                        MlConstants.LEVEL_STEP, task.getProcessInstanceId(),
                        "step:" + task.getId()));
        if (instance.getCompletionDue() != null) {
            task.setDueDate(Date.from(instance.getCompletionDue()));
        }
    }

    private void onProcessStarted(ProcessInstance processInstance) {
        BpmnModel model = repositoryService.getBpmnModel(processInstance.getProcessDefinitionId());
        if (model == null) {
            return;
        }
        Process process = model.getMainProcess();
        SlaReference reference = SlaReference.fromBpmn(process.getExtensionElements());
        if (reference == null || reference.key() == null) {
            return;
        }
        runtimeService.createInstance(reference.key(), reference.version(),
                new SlaRuntimeService.ScopeBinding(processInstance.getTenantId(), ScopeTypes.BPMN,
                        processInstance.getProcessInstanceId(), null,
                        processInstance.getProcessInstanceId(), null,
                        processInstance.getStartUserId(),
                        processInstance.getStartTime() == null ? Instant.now()
                                : processInstance.getStartTime().toInstant(),
                        MlConstants.LEVEL_PROCESS,
                        processInstance.getProcessInstanceId(),
                        "process:" + processInstance.getProcessInstanceId()));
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
