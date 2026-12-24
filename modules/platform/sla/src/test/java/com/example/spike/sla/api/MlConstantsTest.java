package com.example.spike.sla.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.phase1.domain.Phase1Constants;
import com.example.spike.sla.phase1.domain.UrgencyScorer;
import org.junit.jupiter.api.Test;

/**
 * Shared two-system SLA semantics (hardening slice A): one reason
 * set, one long-pause threshold, one extension cap, one urgency
 * scale, breached milestones shift capped at pause start, urgency
 * floor.
 */
class MlConstantsTest {

    @Test
    void sharedConstants() {
        assertThat(Phase1Constants.URGENCY_CAP)
                .isEqualTo(MlConstants.URGENCY_MAX);
        assertThat(MlConstants.LONG_PAUSE_BUSINESS_MINUTES)
                .isEqualTo(24L * 60L);
        assertThat(MlConstants.MAX_EXTENSION_BUSINESS_MINUTES)
                .isEqualTo(30L * 24L * 60L);
        // The classic-origin marker is not a REST pause reason.
        assertThat(MlConstants.PAUSE_REASONS).doesNotContain(
                MlConstants.PAUSE_REASON_CLASSIC_SUSPEND);
    }

    @Test
    void passedMilestoneShiftCappedAtPauseStart() {
        Instant pauseStart = Instant.parse("2026-12-14T03:00:00Z");
        assertThat(MlConstants.passedBeforePause(
                Instant.parse("2026-12-14T02:00:00Z"), pauseStart))
                .isTrue();
        assertThat(MlConstants.passedBeforePause(pauseStart, pauseStart))
                .isTrue();
        assertThat(MlConstants.passedBeforePause(
                Instant.parse("2026-12-14T04:00:00Z"), pauseStart))
                .isFalse();
        assertThat(MlConstants.resumeShiftSeconds(false, 0, 3600))
                .isEqualTo(3600);
        assertThat(MlConstants.resumeShiftSeconds(true, 7200, 3600))
                .isEqualTo(3600);
        assertThat(MlConstants.resumeShiftSeconds(true, 3600, 86400))
                .isEqualTo(3600);
        assertThat(MlConstants.resumeShiftSeconds(true, 0, 3600))
                .isZero();
    }

    @Test
    void urgencyFloorRaisesScoreWithBreakdown() {
        Instant now = Instant.parse("2026-12-14T03:00:00Z");
        UrgencyScorer.Snapshot snapshot = new UrgencyScorer.Snapshot(
                InstanceStates.ACTIVE, null, null, false,
                now.plus(Duration.ofHours(10)), null, false, 0);
        assertThat(UrgencyScorer.score(snapshot, now,
                Duration.ofHours(4)).total()).isZero();

        UrgencyScorer.Score floored = UrgencyScorer.score(snapshot, now,
                Duration.ofHours(4), 80);
        assertThat(floored.total()).isEqualTo(80);
        assertThat(floored.breakdown()).anyMatch(c ->
                UrgencyScorer.CODE_ML_CLOCK_URGENCY.equals(c.code())
                        && c.points() == 80);

        UrgencyScorer.Snapshot overdue = new UrgencyScorer.Snapshot(
                InstanceStates.ACTIVE, null, null, false,
                now.minus(Duration.ofHours(1)), null, true, 0);
        assertThat(UrgencyScorer.score(overdue, now,
                Duration.ofHours(4), 10).total()).isEqualTo(40);
        assertThat(UrgencyScorer.score(snapshot, now,
                Duration.ofHours(4), 500).total()).isEqualTo(100);
    }
}
