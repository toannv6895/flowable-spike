package com.example.spike.audit.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.flowable.cmmn.api.event.FlowableCaseEndedEvent;
import org.junit.jupiter.api.Test;

/**
 * Wave1 regression (hub-audit-regression-qa-runtime-1 /
 * adversarial-1): terminating a case wrote case/completed into the
 * audit trail because the entity state still reads active when
 * CASE_ENDED fires. The event ending state is authoritative.
 */
class WorkAuditCaseEndedUnitTest {

    @Test
    void terminatedEndingStateWinsOverActiveEntityState() {
        assertThat(WorkAuditEventListener.caseEndedSubType(
                FlowableCaseEndedEvent.ENDING_STATE_TERMINATED,
                "active")).isEqualTo("terminated");
    }

    @Test
    void completedEndingStateIsCompleted() {
        assertThat(WorkAuditEventListener.caseEndedSubType(
                FlowableCaseEndedEvent.ENDING_STATE_COMPLETED,
                "active")).isEqualTo("completed");
    }

    @Test
    void missingEndingStateFallsBackToEntityState() {
        assertThat(WorkAuditEventListener.caseEndedSubType(
                null, "terminated")).isEqualTo("terminated");
        assertThat(WorkAuditEventListener.caseEndedSubType(
                null, "completed")).isEqualTo("completed");
        assertThat(WorkAuditEventListener.caseEndedSubType(
                null, null)).isEqualTo("completed");
    }
}
