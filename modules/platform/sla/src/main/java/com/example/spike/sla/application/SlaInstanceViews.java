package com.example.spike.sla.application;

import com.example.spike.sla.api.SlaInstanceView;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;

/**
 * Entity-to-view mapping for SLA instances, kept out of the api
 * record so the api package stays free of infrastructure types
 * (step 6c API-only closure).
 */
public final class SlaInstanceViews {

    private SlaInstanceViews() {
    }

    public static SlaInstanceView of(SlaInstanceEntity e) {
        return new SlaInstanceView(e.getId(), e.getTenantId(),
                e.getDefinitionKey(), e.getDefinitionVersion(),
                e.getScopeType(), e.getScopeId(), e.getTaskId(),
                e.getProcessInstanceId(), e.getCaseInstanceId(),
                e.getState(), e.getTimezone(), e.getCreatedAt(),
                e.getReactionDue(), e.getReactionActual(),
                e.getReactionActor(), e.isReactionBreached(),
                e.getCompletionDue(), e.getCompletionActual(),
                e.getCompletionActor(), e.isCompletionBreached(),
                e.getClaimedBy(), e.getClaimedAt(), e.getSuspendedAt(),
                e.getSuspendedTotalSeconds(), e.getSuspendCount());
    }
}
