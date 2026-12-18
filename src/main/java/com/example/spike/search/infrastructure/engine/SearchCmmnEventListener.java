package com.example.spike.search.infrastructure.engine;

import com.example.spike.search.application.SearchIndexingService;
import com.example.spike.search.domain.SearchConstants;
import jakarta.annotation.PostConstruct;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.engine.CmmnEngineConfiguration;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.task.api.Task;
import org.flowable.variable.api.event.FlowableVariableEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Keeps the search index current from CMMN engine events; see
 * {@link SearchBpmnEventListener} for the after-commit contract.
 */
@Component
public class SearchCmmnEventListener implements FlowableEventListener {

    private static final Logger log =
            LoggerFactory.getLogger(SearchCmmnEventListener.class);

    private final CmmnEngineConfiguration engineConfiguration;
    private final SearchIndexingService indexing;

    public SearchCmmnEventListener(
            CmmnEngineConfiguration engineConfiguration,
            SearchIndexingService indexing) {
        this.engineConfiguration = engineConfiguration;
        this.indexing = indexing;
    }

    @PostConstruct
    public void register() {
        engineConfiguration.getEventDispatcher().addEventListener(this,
                FlowableEngineEventType.CASE_STARTED,
                FlowableEngineEventType.CASE_ENDED,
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
                case CASE_STARTED, BUSINESS_STATUS_UPDATED ->
                        indexing.scheduleRefresh(tenant(event), 
                                SearchConstants.TYPE_CASE, caseId(event),
                                null);
                case CASE_ENDED -> indexing.scheduleRefresh(tenant(event), 
                        SearchConstants.TYPE_CASE, caseId(event),
                        SearchConstants.STATUS_COMPLETED);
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
                case ENTITY_DELETED -> {
                    if (entity(event) instanceof Task task) {
                        indexing.scheduleRefresh(tenant(event),
                                SearchConstants.TYPE_TASK, task.getId(),
                                null);
                    }
                }
                default -> {
                }
            }
        } catch (RuntimeException e) {
            log.error("Search CMMN event handling failed for {}: {}",
                    event.getType(), e.getMessage(), e);
        }
    }

    private void onVariable(FlowableEvent event) {
        if (event instanceof FlowableVariableEvent variable
                && variable.getTaskId() != null) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_TASK,
                    variable.getTaskId(), null);
        }
        String caseId = caseId(event);
        if (caseId != null) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_CASE, caseId,
                    null);
        }
    }

    private void onEntityState(FlowableEvent event) {
        Object entity = entity(event);
        if (entity instanceof CaseInstance instance) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_CASE,
                    instance.getId(), null);
        } else if (entity instanceof Task task) {
            indexing.scheduleRefresh(tenant(event), SearchConstants.TYPE_TASK,
                    task.getId(), null);
        }
    }

    private String tenant(FlowableEvent event) {
        Object entity = entity(event);
        if (entity instanceof Task task) {
            return task.getTenantId();
        }
        if (entity instanceof CaseInstance instance) {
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

    private String caseId(FlowableEvent event) {
        if (entity(event) instanceof CaseInstance instance) {
            return instance.getId();
        }
        return event instanceof FlowableEngineEvent engineEvent
                ? engineEvent.getScopeId() : null;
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
