package com.example.spike.sla.api;

import java.time.Instant;

import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;

/** API view of an SLA instance, including SLA-06 audit fields. */
public record SlaInstanceView(Long id, String tenantId, String definitionKey, int definitionVersion,
                              String scopeType, String scopeId, String taskId, String processInstanceId,
                              String caseInstanceId, String state, String timezone, Instant createdAt,
                              Instant reactionDue, Instant reactionActual, String reactionActor,
                              boolean reactionBreached, Instant completionDue, Instant completionActual,
                              String completionActor, boolean completionBreached,
                              String claimedBy, Instant claimedAt, Instant suspendedAt,
                              long suspendedTotalSeconds, int suspendCount) {

    public static SlaInstanceView of(SlaInstanceEntity e) {
        return new SlaInstanceView(e.getId(), e.getTenantId(), e.getDefinitionKey(), e.getDefinitionVersion(),
                e.getScopeType(), e.getScopeId(), e.getTaskId(), e.getProcessInstanceId(),
                e.getCaseInstanceId(), e.getState(), e.getTimezone(), e.getCreatedAt(),
                e.getReactionDue(), e.getReactionActual(), e.getReactionActor(), e.isReactionBreached(),
                e.getCompletionDue(), e.getCompletionActual(), e.getCompletionActor(),
                e.isCompletionBreached(), e.getClaimedBy(), e.getClaimedAt(), e.getSuspendedAt(),
                e.getSuspendedTotalSeconds(), e.getSuspendCount());
    }
}
