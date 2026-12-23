package com.example.spike.audit.application;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.annotation.PostConstruct;
import org.flowable.cmmn.api.event.FlowableCaseEndedEvent;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.engine.CmmnEngineConfiguration;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditDefaults;

/**
 * Scoped business audit for the Work audit-trail tab: creating a
 * case/process and creating/completing its tasks must leave audit
 * entries on that scope (create -&gt; audit exists), whoever started
 * it (Work Create New, start form, modeling runtime, API). Engine
 * events are the one choke point all those paths share.
 *
 * <p>Task events are split by scope to avoid double-writing a CMMN
 * task from both engines: BPMN writes tasks with a process instance
 * (or standalone tasks, scoped to the task itself), CMMN writes
 * tasks with a case scope.
 */
@Component
public class WorkAuditEventListener implements FlowableEventListener {

    private static final Logger LOG = LoggerFactory.getLogger(
            WorkAuditEventListener.class);

    static final String TYPE_CASE = "case";
    static final String TYPE_PROCESS = "process";
    static final String TYPE_TASK = "task";
    static final String SUB_CREATED = "created";
    static final String SUB_COMPLETED = "completed";
    static final String SUB_TERMINATED = "terminated";

    private final ProcessEngineConfigurationImpl bpmnConfiguration;
    private final CmmnEngineConfiguration cmmnConfiguration;
    private final AuditTrail audit;

    public WorkAuditEventListener(
            ProcessEngineConfigurationImpl bpmnConfiguration,
            CmmnEngineConfiguration cmmnConfiguration,
            AuditTrail audit) {
        this.bpmnConfiguration = bpmnConfiguration;
        this.cmmnConfiguration = cmmnConfiguration;
        this.audit = audit;
    }

    @PostConstruct
    public void register() {
        bpmnConfiguration.getEventDispatcher().addEventListener(this,
                FlowableEngineEventType.PROCESS_STARTED,
                FlowableEngineEventType.PROCESS_COMPLETED,
                FlowableEngineEventType.PROCESS_CANCELLED,
                FlowableEngineEventType.TASK_CREATED,
                FlowableEngineEventType.TASK_COMPLETED);
        cmmnConfiguration.getEventDispatcher().addEventListener(this,
                FlowableEngineEventType.CASE_STARTED,
                FlowableEngineEventType.CASE_ENDED,
                FlowableEngineEventType.TASK_CREATED,
                FlowableEngineEventType.TASK_COMPLETED);
    }

    @Override
    public void onEvent(FlowableEvent event) {
        try {
            FlowableEngineEventType type =
                    (FlowableEngineEventType) event.getType();
            Object entity = event instanceof FlowableEntityEvent entityEvent
                    ? entityEvent.getEntity() : null;
            switch (type) {
                case PROCESS_STARTED -> {
                    if (entity instanceof ProcessInstance instance) {
                        // PROCESS_STARTED entity is the root execution:
                        // getId() is the execution id, the trail scope
                        // must be the process instance id.
                        record(instance.getTenantId(),
                                AuditDefaults.SCOPE_BPMN,
                                instance.getProcessInstanceId() != null
                                        ? instance.getProcessInstanceId()
                                        : instance.getId(),
                                null, instance.getProcessDefinitionId(),
                                TYPE_PROCESS, SUB_CREATED,
                                instance.getName(),
                                instance.getStartUserId());
                    }
                }
                case PROCESS_COMPLETED, PROCESS_CANCELLED -> {
                    if (entity instanceof ProcessInstance instance) {
                        record(instance.getTenantId(),
                                AuditDefaults.SCOPE_BPMN,
                                instance.getProcessInstanceId() != null
                                        ? instance.getProcessInstanceId()
                                        : instance.getId(),
                                null, instance.getProcessDefinitionId(),
                                TYPE_PROCESS,
                                type == FlowableEngineEventType
                                        .PROCESS_COMPLETED
                                        ? SUB_COMPLETED : SUB_TERMINATED,
                                instance.getName(),
                                instance.getStartUserId());
                    }
                }
                case CASE_ENDED -> {
                    if (entity instanceof CaseInstance instance) {
                        // CASE_ENDED covers natural completion and
                        // termination. The entity state does NOT tell
                        // them apart yet at event time (it still reads
                        // active on terminate, wave1 regression); the
                        // event's own ending state does.
                        String endingState = event
                                instanceof FlowableCaseEndedEvent ended
                                ? ended.getEndingState() : null;
                        record(instance.getTenantId(),
                                AuditDefaults.SCOPE_CMMN, instance.getId(),
                                null, instance.getCaseDefinitionId(),
                                TYPE_CASE,
                                caseEndedSubType(endingState,
                                        instance.getState()),
                                instance.getName(),
                                instance.getStartUserId());
                    }
                }
                case CASE_STARTED -> {
                    if (entity instanceof CaseInstance instance) {
                        record(instance.getTenantId(),
                                AuditDefaults.SCOPE_CMMN, instance.getId(),
                                null, instance.getCaseDefinitionId(),
                                TYPE_CASE, SUB_CREATED,
                                instance.getName(),
                                instance.getStartUserId());
                    }
                }
                case TASK_CREATED, TASK_COMPLETED -> {
                    if (entity instanceof Task task) {
                        recordTask(task,
                                type == FlowableEngineEventType.TASK_CREATED
                                        ? SUB_CREATED : SUB_COMPLETED);
                    }
                }
                default -> {
                    // Not registered for other types.
                }
            }
        } catch (RuntimeException e) {
            // Audit must never break the business action.
            LOG.warn("Work audit event handling failed for {}: {}",
                    event.getType(), e.getMessage());
        }
    }

    /**
     * Lifecycle sub-type for a case end: the event ending state is
     * authoritative; the entity state is only a fallback for an
     * event that carries none. A terminated case must never be
     * recorded as completed (audit integrity).
     */
    static String caseEndedSubType(String endingState,
                                   String entityState) {
        if (FlowableCaseEndedEvent.ENDING_STATE_TERMINATED
                .equals(endingState)) {
            return SUB_TERMINATED;
        }
        if (FlowableCaseEndedEvent.ENDING_STATE_COMPLETED
                .equals(endingState)) {
            return SUB_COMPLETED;
        }
        return entityState != null && entityState.toLowerCase()
                .contains("terminat")
                ? SUB_TERMINATED : SUB_COMPLETED;
    }

    private void recordTask(Task task, String subType) {
        String scopeType;
        String scopeId;
        if (task.getScopeId() != null) {
            scopeType = AuditDefaults.SCOPE_CMMN;
            scopeId = task.getScopeId();
        } else if (task.getProcessInstanceId() != null) {
            scopeType = AuditDefaults.SCOPE_BPMN;
            scopeId = task.getProcessInstanceId();
        } else {
            scopeType = AuditDefaults.SCOPE_TASK;
            scopeId = task.getId();
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", task.getId());
        if (task.getName() != null) {
            payload.put("taskName", task.getName());
        }
        if (task.getAssignee() != null) {
            payload.put("assignee", task.getAssignee());
        }
        String creator = Authentication.getAuthenticatedUserId();
        if ("anonymousUser".equals(creator)) {
            creator = null;
        }
        audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId(task.getTenantId())
                .scopeType(scopeType).scopeId(scopeId)
                .subScopeId(task.getId())
                .scopeDefinitionId(task.getScopeDefinitionId() != null
                        ? task.getScopeDefinitionId()
                        : task.getProcessDefinitionId())
                .type(TYPE_TASK).subType(subType)
                .content(task.getName())
                .creatorId(creator)
                .payload(payload));
    }

    private void record(String tenantId, String scopeType, String scopeId,
                        String subScopeId, String scopeDefinitionId,
                        String type, String subType, String content,
                        String startedBy) {
        String creator = Authentication.getAuthenticatedUserId();
        if (creator == null || creator.isBlank()
                || "anonymousUser".equals(creator)) {
            creator = startedBy;
        }
        if ("anonymousUser".equals(creator)) {
            creator = null;
        }
        audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId(tenantId)
                .scopeType(scopeType).scopeId(scopeId)
                .subScopeId(subScopeId)
                .scopeDefinitionId(scopeDefinitionId)
                .type(type).subType(subType)
                .content(content)
                .creatorId(creator));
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
