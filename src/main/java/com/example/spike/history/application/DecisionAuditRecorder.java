package com.example.spike.history.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.history.domain.HistoryConstants;
import com.example.spike.history.infrastructure.persistence.DecisionAuditEntity;
import com.example.spike.history.infrastructure.persistence.DecisionAuditRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes historic DMN decision executions to {@code decision_audit}
 * when a decisionService step or a direct DMN evaluate runs. Native
 * engine decision tasks (BPMN business-rule / CMMN decision task) are
 * recorded by the DMN engine itself and merged at read time.
 *
 * <p>Recording never fails the decision: a write error is logged and
 * swallowed (own transaction, so it cannot poison the caller's).
 */
@Service
public class DecisionAuditRecorder {

    private static final Logger LOG =
            LoggerFactory.getLogger(DecisionAuditRecorder.class);

    /** Scope a decision ran in; all fields optional. */
    public record Scope(String scopeType, String scopeId,
                        String processInstanceId, String caseInstanceId,
                        String taskId, String activityId, String actor) {

        public static final Scope NONE =
                new Scope(null, null, null, null, null, null, null);

        public Scope withActor(String actorId) {
            return new Scope(scopeType, scopeId, processInstanceId,
                    caseInstanceId, taskId, activityId,
                    actor != null ? actor : actorId);
        }
    }

    private final DecisionAuditRepository repository;

    public DecisionAuditRecorder(DecisionAuditRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String tenant, String source,
                       String decisionServiceKey, String decisionKey,
                       String decisionId, Scope scope,
                       Map<String, Object> inputs,
                       Map<String, Object> outputs,
                       List<Map<String, Object>> results,
                       boolean failed, String errorMessage,
                       long durationMs) {
        try {
            DecisionAuditEntity row = new DecisionAuditEntity();
            row.setId(UUID.randomUUID().toString());
            row.setTenantId(HistoryConstants.effectiveTenant(tenant));
            row.setSource(source);
            row.setDecisionServiceKey(decisionServiceKey);
            row.setDecisionKey(decisionKey == null
                    ? decisionId : decisionKey);
            row.setDecisionId(decisionId);
            Scope safe = scope == null ? Scope.NONE : scope;
            row.setScopeType(safe.scopeType());
            row.setScopeId(safe.scopeId());
            row.setProcessInstanceId(safe.processInstanceId());
            row.setCaseInstanceId(safe.caseInstanceId());
            row.setTaskId(safe.taskId());
            row.setActivityId(safe.activityId());
            row.setActor(safe.actor());
            row.setInputsJson(HistoryRedaction.toJson(inputs));
            row.setOutputsJson(HistoryRedaction.toJson(outputs));
            row.setResultsJson(HistoryRedaction.toJson(results));
            row.setFailed(failed);
            row.setErrorMessage(errorMessage == null ? null
                    : errorMessage.substring(0,
                            Math.min(2000, errorMessage.length())));
            row.setDurationMs(durationMs);
            row.setCreatedAt(Instant.now());
            repository.saveAndFlush(row);
        } catch (RuntimeException e) {
            LOG.warn("Decision audit write failed for {}: {}",
                    decisionKey, e.getMessage());
        }
    }
}
