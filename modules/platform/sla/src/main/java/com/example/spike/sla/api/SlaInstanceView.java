package com.example.spike.sla.api;

import java.time.Instant;

/** API view of an SLA instance, including SLA-06 audit fields. */
public record SlaInstanceView(Long id, String tenantId, String definitionKey, int definitionVersion,
                              String scopeType, String scopeId, String taskId, String processInstanceId,
                              String caseInstanceId, String state, String timezone, Instant createdAt,
                              Instant reactionDue, Instant reactionActual, String reactionActor,
                              boolean reactionBreached, Instant completionDue, Instant completionActual,
                              String completionActor, boolean completionBreached,
                              String claimedBy, Instant claimedAt, Instant suspendedAt,
                              long suspendedTotalSeconds, int suspendCount) {

}
