package com.example.spike.notification.infrastructure.engine;

import com.example.spike.notification.application.NotificationTriggerService;
import jakarta.annotation.PostConstruct;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * BPMN lifecycle hooks for notification models (instance/task events
 * + business status). Triggers run after commit; see
 * {@link NotificationTriggerService}.
 */
@Component
public class NotificationBpmnEventListener implements FlowableEventListener {

    private static final Logger log = LoggerFactory.getLogger(
            NotificationBpmnEventListener.class);

    private final ProcessEngineConfigurationImpl engineConfiguration;
    private final NotificationTriggerService triggers;

    public NotificationBpmnEventListener(
            ProcessEngineConfigurationImpl engineConfiguration,
            NotificationTriggerService triggers) {
        this.engineConfiguration = engineConfiguration;
        this.triggers = triggers;
    }

    @PostConstruct
    public void register() {
        engineConfiguration.getEventDispatcher().addEventListener(this,
                FlowableEngineEventType.PROCESS_STARTED,
                FlowableEngineEventType.PROCESS_COMPLETED,
                FlowableEngineEventType.PROCESS_CANCELLED,
                FlowableEngineEventType.TASK_CREATED,
                FlowableEngineEventType.TASK_ASSIGNED,
                FlowableEngineEventType.TASK_COMPLETED,
                FlowableEngineEventType.BUSINESS_STATUS_UPDATED);
    }

    @Override
    public void onEvent(FlowableEvent event) {
        try {
            FlowableEngineEventType type =
                    (FlowableEngineEventType) event.getType();
            String mapped = switch (type) {
                case PROCESS_STARTED -> "instanceCreated";
                case PROCESS_COMPLETED -> "instanceCompleted";
                case PROCESS_CANCELLED -> "instanceCancelled";
                case TASK_CREATED -> "taskCreated";
                case TASK_ASSIGNED -> "taskAssigned";
                case TASK_COMPLETED -> "taskCompleted";
                case BUSINESS_STATUS_UPDATED -> "businessStatusChanged";
                default -> null;
            };
            if (mapped == null) {
                return;
            }
            Object entity = event instanceof FlowableEntityEvent entityEvent
                    ? entityEvent.getEntity() : null;
            Task task = entity instanceof Task t ? t : null;
            ProcessInstance instance =
                    entity instanceof ProcessInstance p ? p : null;
            String processId = instance != null
                    ? instance.getProcessInstanceId()
                    : task != null ? task.getProcessInstanceId()
                    : event instanceof FlowableEngineEvent engineEvent
                            ? engineEvent.getProcessInstanceId() : null;
            String tenant = task != null ? task.getTenantId()
                    : instance != null ? instance.getTenantId() : null;
            String definitionId = instance != null
                    ? instance.getProcessDefinitionId()
                    : task != null ? task.getProcessDefinitionId() : null;
            triggers.schedule(new NotificationTriggerService.Snapshot(
                    tenant, mapped, processId, null,
                    task == null ? null : task.getId(),
                    task == null ? null : task.getAssignee(),
                    task == null ? null : task.getOwner(),
                    definitionId));
        } catch (RuntimeException e) {
            log.error("Notification BPMN event handling failed for {}: {}",
                    event.getType(), e.getMessage(), e);
        }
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
