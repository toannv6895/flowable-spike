package com.example.spike.search.infrastructure.engine;

import com.example.spike.search.application.SearchIndexingService;
import com.example.spike.search.domain.SearchConstants;
import jakarta.annotation.PostConstruct;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.flowable.variable.api.event.FlowableVariableEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Keeps the search index current from BPMN engine events (the same
 * hook pattern as the SLA listener). Refreshes are scheduled
 * after-commit by {@link SearchIndexingService}; identity-link
 * changes have no engine event and are refreshed by the Work hooks /
 * rebuild instead.
 */
@Component
public class SearchBpmnEventListener implements FlowableEventListener {

    private static final Logger log =
            LoggerFactory.getLogger(SearchBpmnEventListener.class);

    private final ProcessEngineConfigurationImpl engineConfiguration;
    private final SearchIndexingService indexing;

    public SearchBpmnEventListener(
            ProcessEngineConfigurationImpl engineConfiguration,
            SearchIndexingService indexing) {
        this.engineConfiguration = engineConfiguration;
        this.indexing = indexing;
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
                FlowableEngineEventType.TASK_DUEDATE_CHANGED,
                FlowableEngineEventType.TASK_NAME_CHANGED,
                FlowableEngineEventType.TASK_OWNER_CHANGED,
                FlowableEngineEventType.VARIABLE_CREATED,
                FlowableEngineEventType.VARIABLE_UPDATED,
                FlowableEngineEventType.VARIABLE_DELETED,
                FlowableEngineEventType.BUSINESS_STATUS_UPDATED,
                FlowableEngineEventType.ENTITY_SUSPENDED,
                FlowableEngineEventType.ENTITY_ACTIVATED,
                FlowableEngineEventType.ENTITY_DELETED);
    }

    @Override
    public void onEvent(FlowableEvent event) {
        try {
            FlowableEngineEventType type =
                    (FlowableEngineEventType) event.getType();
            switch (type) {
                case PROCESS_STARTED, BUSINESS_STATUS_UPDATED -> {
                    String id = processId(event);
                    indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_PROCESS,
                            id, null);
                }
                case PROCESS_COMPLETED -> indexing.scheduleRefresh(tenant(event), 
                        SearchConstants.TYPE_PROCESS, processId(event),
                        SearchConstants.STATUS_COMPLETED);
                case PROCESS_CANCELLED -> indexing.scheduleRefresh(tenant(event), 
                        SearchConstants.TYPE_PROCESS, processId(event),
                        SearchConstants.STATUS_TERMINATED);
                case TASK_CREATED, TASK_ASSIGNED, TASK_DUEDATE_CHANGED,
                        TASK_NAME_CHANGED, TASK_OWNER_CHANGED ->
                        indexing.scheduleRefresh(tenant(event), 
                                SearchConstants.TYPE_TASK, taskId(event),
                                null);
                case TASK_COMPLETED -> indexing.scheduleRefresh(tenant(event), 
                        SearchConstants.TYPE_TASK, taskId(event),
                        SearchConstants.STATUS_COMPLETED);
                case VARIABLE_CREATED, VARIABLE_UPDATED,
                        VARIABLE_DELETED -> onVariable(event);
                case ENTITY_SUSPENDED, ENTITY_ACTIVATED ->
                        onEntityState(event);
                case ENTITY_DELETED -> onEntityDeleted(event);
                default -> {
                }
            }
        } catch (RuntimeException e) {
            log.error("Search BPMN event handling failed for {}: {}",
                    event.getType(), e.getMessage(), e);
        }
    }

    private void onVariable(FlowableEvent event) {
        if (event instanceof FlowableVariableEvent variable
                && variable.getTaskId() != null) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_TASK,
                    variable.getTaskId(), null);
        }
        String processId = processId(event);
        if (processId != null) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_PROCESS,
                    processId, null);
        }
    }

    private void onEntityState(FlowableEvent event) {
        Object entity = entity(event);
        if (entity instanceof ProcessInstance instance) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_PROCESS,
                    instance.getProcessInstanceId(), null);
        } else if (entity instanceof Task task) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_TASK,
                    task.getId(), null);
        }
    }

    private void onEntityDeleted(FlowableEvent event) {
        // Only tasks, and with no lifecycle hint: task entities are
        // also deleted on case/process termination, where the
        // historic row classifies the task correctly. Explicit
        // Work abandon marks deleted through WorkTaskService.
        if (entity(event) instanceof Task task) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_TASK,
                    task.getId(), null);
        }
    }

    private String tenant(FlowableEvent event) {
        Object entity = entity(event);
        if (entity instanceof Task task) {
            return task.getTenantId();
        }
        if (entity instanceof ProcessInstance instance) {
            return instance.getTenantId();
        }
        return null;
    }

    private Object entity(FlowableEvent event) {
        return event instanceof FlowableEntityEvent entityEvent
                ? entityEvent.getEntity() : null;
    }

    private String taskId(FlowableEvent event) {
        return entity(event) instanceof Task task ? task.getId() : null;
    }

    private String processId(FlowableEvent event) {
        if (entity(event) instanceof ProcessInstance instance) {
            return instance.getProcessInstanceId();
        }
        return event instanceof FlowableEngineEvent engineEvent
                ? engineEvent.getProcessInstanceId() : null;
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
