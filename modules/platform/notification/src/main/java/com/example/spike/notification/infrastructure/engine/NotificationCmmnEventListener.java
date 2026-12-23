package com.example.spike.notification.infrastructure.engine;

import com.example.spike.notification.application.NotificationTriggerService;
import jakarta.annotation.PostConstruct;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.engine.CmmnEngineConfiguration;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.task.api.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * CMMN lifecycle hooks for notification models. CASE_ENDED maps to
 * instanceCompleted (the engine event does not distinguish cancel;
 * partial). Stage/milestone/identity-link events are not hooked yet.
 */
@Component
public class NotificationCmmnEventListener implements FlowableEventListener {

    private static final Logger log = LoggerFactory.getLogger(
            NotificationCmmnEventListener.class);

    private final CmmnEngineConfiguration engineConfiguration;
    private final NotificationTriggerService triggers;

    public NotificationCmmnEventListener(
            CmmnEngineConfiguration engineConfiguration,
            NotificationTriggerService triggers) {
        this.engineConfiguration = engineConfiguration;
        this.triggers = triggers;
    }

    @PostConstruct
    public void register() {
        engineConfiguration.getEventDispatcher().addEventListener(this,
                FlowableEngineEventType.CASE_STARTED,
                FlowableEngineEventType.CASE_ENDED,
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
                case CASE_STARTED -> "instanceCreated";
                case CASE_ENDED -> "instanceCompleted";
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
            CaseInstance instance =
                    entity instanceof CaseInstance c ? c : null;
            String caseId = instance != null ? instance.getId()
                    : task != null ? task.getScopeId()
                    : event instanceof FlowableEngineEvent engineEvent
                            ? engineEvent.getScopeId() : null;
            if (caseId == null) {
                return;
            }
            String tenant = task != null ? task.getTenantId()
                    : instance != null ? instance.getTenantId() : null;
            String definitionId = instance != null
                    ? instance.getCaseDefinitionId()
                    : task != null ? task.getScopeDefinitionId() : null;
            triggers.schedule(new NotificationTriggerService.Snapshot(
                    tenant, mapped, null, caseId,
                    task == null ? null : task.getId(),
                    task == null ? null : task.getAssignee(),
                    task == null ? null : task.getOwner(),
                    definitionId));
        } catch (RuntimeException e) {
            log.error("Notification CMMN event handling failed for {}: {}",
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
