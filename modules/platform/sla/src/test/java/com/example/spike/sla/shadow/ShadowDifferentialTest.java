package com.example.spike.sla.shadow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Instant;
import java.time.ZoneId;

import com.example.spike.sla.application.BusinessCalendarEngine;
import com.example.spike.sla.domain.CalendarTypes;
import com.example.spike.sla.domain.WorkingSchedule;
import org.junit.jupiter.api.Test;

/**
 * Shadow differential slice: fail-closed gate, divergence categories
 * between the classic and multilevel clock cores, corpus metrics,
 * and the observer's never-throw / never-record-when-off contract.
 * Production behaviour is unchanged: gate off is the default.
 */
class ShadowDifferentialTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private final BusinessCalendarEngine engine = new BusinessCalendarEngine();
    private final ClockCoreSemantics semantics =
            new ClockCoreSemantics(engine);

    private ShadowDifferentialService service(String enabled, String tenants) {
        return new ShadowDifferentialService(
                new SlaShadowGate(enabled, tenants), semantics);
    }

    @Test
    void gateIsFailClosedByDefaultAndOnAnyMisconfiguration() {
        assertThat(new SlaShadowGate("", "").isEnabledFor("t1")).isFalse();
        assertThat(new SlaShadowGate(null, null).isEnabledFor("t1")).isFalse();
        // Master on but empty allowlist enables nobody.
        assertThat(new SlaShadowGate("true", "").isEnabledFor("t1")).isFalse();
        // Allowlist without master switch enables nobody.
        assertThat(new SlaShadowGate("", "t1").isEnabledFor("t1")).isFalse();
        // Typos are off, not on.
        assertThat(new SlaShadowGate("yes", "t1").isEnabledFor("t1")).isFalse();
        assertThat(new SlaShadowGate("1", "t1").isEnabledFor("t1")).isFalse();
        // Exact tenant match only.
        SlaShadowGate gate = new SlaShadowGate(" true ", "t1, t2");
        assertThat(gate.isEnabledFor("t1")).isTrue();
        assertThat(gate.isEnabledFor("t2")).isTrue();
        assertThat(gate.isEnabledFor("t3")).isFalse();
        assertThat(gate.isEnabledFor(null)).isFalse();
        assertThat(gate.isEnabledFor("")).isFalse();
    }

    @Test
    void shortPauseInWorkingHoursDivergesOnlyByClassicRounding() {
        var divergence = service("true", "t1").compare(
                Instant.parse("2026-12-14T03:00:00Z"),
                Instant.parse("2026-12-14T04:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"), false, VN,
                WorkingSchedule.preset(CalendarTypes.PRESET_STANDARD), null);
        assertThat(divergence.category())
                .isEqualTo(ShadowConstants.CAT_ROUNDING_1S);
        assertThat(divergence.deltaSeconds()).isEqualTo(-1);
    }

    @Test
    void pauseAfterBreachCapsBothCoresAtPauseStart() {
        // Hardening slice A unified the breached rule before this
        // merge: both cores shift an already-crossed milestone at
        // most up to the pause start, so the pre-hardening
        // freeze-vs-shift divergence is gone (integrator merge
        // 2026-12-24, measured on the merged tree).
        var divergence = service("true", "t1").compare(
                Instant.parse("2026-12-14T08:00:00Z"),
                Instant.parse("2026-12-15T03:00:00Z"),
                Instant.parse("2026-12-14T05:00:00Z"), true, VN,
                WorkingSchedule.preset(CalendarTypes.PRESET_STANDARD), null);
        assertThat(divergence.category())
                .isEqualTo(ShadowConstants.CAT_MATCH);
        assertThat(divergence.classicDue())
                .isEqualTo(Instant.parse("2026-12-14T08:00:00Z"));
        assertThat(divergence.mlDue())
                .isEqualTo(divergence.classicDue());
        assertThat(divergence.deltaSeconds()).isZero();
    }

    @Test
    void pauseOutsideWorkingHoursShiftsOnlyClassicRounding() {
        var divergence = service("true", "t1").compare(
                Instant.parse("2026-12-14T15:00:00Z"),
                Instant.parse("2026-12-14T23:00:00Z"),
                Instant.parse("2026-12-15T10:00:00Z"), false, VN,
                WorkingSchedule.preset(CalendarTypes.PRESET_STANDARD), null);
        assertThat(divergence.pauseBusinessSeconds()).isZero();
        assertThat(divergence.category())
                .isEqualTo(ShadowConstants.CAT_PAUSE_OUTSIDE_WORKING);
        // One working second of rounding spills over the day boundary:
        // classic due lands next morning, 15 wall hours later.
        assertThat(divergence.deltaBusinessSeconds()).isEqualTo(-1);
        assertThat(divergence.deltaSeconds()).isEqualTo(-54001);
    }

    @Test
    void observerRecordsNothingWhenGateOffAndNeverThrows() {
        ShadowDifferentialService off = service("", "");
        off.observeResume("t1", ShadowConstants.SOURCE_ML,
                Instant.parse("2026-12-14T03:00:00Z"),
                Instant.parse("2026-12-14T04:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"), false,
                Instant.parse("2026-12-14T11:00:00Z"), VN,
                WorkingSchedule.preset(CalendarTypes.PRESET_STANDARD), null);
        assertThat(off.snapshot().observations()).isZero();

        ShadowDifferentialService on = service("true", "t1");
        // Null due / broken inputs must not reach the caller.
        assertThatCode(() -> on.observeResume("t1",
                ShadowConstants.SOURCE_ML, null, null, null, false, null,
                VN, null, null)).doesNotThrowAnyException();
        assertThat(on.snapshot().observations()).isZero();
    }

    @Test
    void observerFlagsActualMismatchAsDrift() {
        ShadowDifferentialService on = service("true", "t1");
        on.observeResume("t1", ShadowConstants.SOURCE_ML,
                Instant.parse("2026-12-14T03:00:00Z"),
                Instant.parse("2026-12-14T04:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"), false,
                // Production wrote something neither core predicts.
                Instant.parse("2026-12-14T12:00:00Z"), VN,
                WorkingSchedule.preset(CalendarTypes.PRESET_STANDARD), null);
        var snapshot = on.snapshot();
        assertThat(snapshot.observations()).isEqualTo(1);
        assertThat(snapshot.byCategory())
                .containsEntry(ShadowConstants.CAT_ACTUAL_MISMATCH, 1L);
    }

    @Test
    void corpusReportCoversPersonasAndQuantifiesDivergence() {
        ShadowCorpusRunner runner = new ShadowCorpusRunner(engine,
                service("true", "t1"));
        var report = runner.run();
        assertThat(report.scenarios()).isEqualTo(14);
        // Pinned corpus outcome on the merged tree (hardening
        // slice A + shadow, integrator 2026-12-24): the no-pause
        // persona and both pause-after-breach personas match (the
        // capped-shift rule is shared now); the rest diverge,
        // mostly by the classic +1s rounding (which spills over
        // day/holiday boundaries in wall time).
        assertThat(report.matched()).isEqualTo(3);
        assertThat(report.diverged()).isEqualTo(11);
        assertThat(report.byCategory()).containsEntry(
                ShadowConstants.CAT_ROUNDING_1S, 10L)
                .containsEntry(ShadowConstants.CAT_MATCH, 3L)
                .containsEntry(
                        ShadowConstants.CAT_PAUSE_OUTSIDE_WORKING, 1L)
                .doesNotContainKey(
                        ShadowConstants.CAT_BREACHED_FREEZE_VS_SHIFT);
        assertThat(report.matched() + report.diverged())
                .isEqualTo(report.scenarios());
        // No-pause persona must match exactly; breached personas
        // match under the shared capped-shift rule (slice A).
        assertThat(report.results())
                .filteredOn(r -> r.name().equals("khong-pause"))
                .singleElement()
                .satisfies(r -> assertThat(r.deltaSeconds()).isZero());
        assertThat(report.results())
                .filteredOn(r -> r.name().equals("pause-sau-breach"))
                .allSatisfy(r -> assertThat(r.deltaSeconds()).isZero());
        assertThat(report.maxAbsDeltaSeconds()).isGreaterThan(3600);
        // Regulator persona: ML deadline pushed past frozen regulator.
        assertThat(report.results())
                .filteredOn(r -> r.persona().equals("co-quan-quan-ly"))
                .singleElement()
                .satisfies(r -> assertThat(r.mlPastRegulator()).isTrue());
        // Deterministic: second run identical.
        assertThat(runner.run()).isEqualTo(report);
    }
}
