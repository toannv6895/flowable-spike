package com.example.spike.sla.engine;

import java.time.Instant;
import java.util.Date;

import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.ScopeTypes;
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
 */
@Component
public class SlaBpmnEventListener implements FlowableEventListener {

    private static final Logger log = LoggerFactory.getLogger(SlaBpmnEventListener.class);

    private final ProcessEngineConfigurationImpl processEngineConfiguration;
    private final RepositoryService repositoryService;
    private final SlaRuntimeService runtimeService;

    public SlaBpmnEventListener(ProcessEngineConfigurationImpl processEngineConfiguration,
                                RepositoryService repositoryService,
                                SlaRuntimeService runtimeService) {
        this.processEngineConfiguration = processEngineConfiguration;
        this.repositoryService = repositoryService;
        this.runtimeService = runtimeService;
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
                    completeAfterCommit(ScopeTypes.TASK, task.getId(), task.getAssignee());
                }
                case PROCESS_STARTED -> onProcessStarted((ProcessInstance) entity);
                case PROCESS_COMPLETED, PROCESS_CANCELLED -> {
                    if (entity instanceof ProcessInstance processInstance) {
                        completeAfterCommit(ScopeTypes.BPMN, processInstance.getProcessInstanceId(), null);
                    } else if (event instanceof FlowableEngineEvent engineEvent) {
                        completeAfterCommit(ScopeTypes.BPMN,
                                engineEvent.getProcessInstanceId(), null);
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
                        task.getAssignee(), createdAt));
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
                                : processInstance.getStartTime().toInstant()));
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
