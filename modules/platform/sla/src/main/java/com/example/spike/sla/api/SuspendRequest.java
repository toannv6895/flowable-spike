package com.example.spike.sla.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Suspend request body. {@code reason} is the free-text audit reason
 * existing clients send; {@code reasonCode} optionally carries the
 * shared closed pause reason (validated when present).
 * {@code note}/{@code approverId}/{@code plannedBusinessMinutes}
 * feed the paired multilevel pause, whose long-pause approver rule
 * applies to the classic suspend too (hardening slice A). All fields
 * optional: an empty body keeps working and records the multilevel
 * pause reason as CLASSIC_SUSPEND.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SuspendRequest(String reason, String reasonCode,
                             String note, String approverId,
                             String plannedBusinessMinutes) {
}
