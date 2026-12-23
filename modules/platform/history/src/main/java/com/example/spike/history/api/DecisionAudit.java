package com.example.spike.history.api;

import java.util.List;
import java.util.Map;

/**
 * Historic DMN decision execution recording (step 6c, DL-6-9).
 * Recording never fails the decision: a write error is logged and
 * swallowed in its own transaction. Consumer modules are
 * allowlisted in ArchitectureRatchetTest (decisionservice,
 * modeling).
 */
public interface DecisionAudit {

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

    void record(String tenant, String source,
                String decisionServiceKey, String decisionKey,
                String decisionId, Scope scope,
                Map<String, Object> inputs,
                Map<String, Object> outputs,
                List<Map<String, Object>> results,
                boolean failed, String errorMessage, long durationMs);
}
