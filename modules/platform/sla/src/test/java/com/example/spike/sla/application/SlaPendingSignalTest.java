package com.example.spike.sla.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.org.api.OrgException;
import com.example.spike.org.api.OrgModels;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalEntity;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalRepository;
import com.example.spike.sla.multilevel.application.MlEscalationActionListener;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;

/**
 * S5/S6 regressions (design §4.5): pending-signal recording,
 * sweeper claim/replay/backoff/FAILED, and the escalation fast
 * path. Repository conditional updates are mocked here (their SQL
 * guard is the same claim pattern as S4); handler-level behaviour
 * — what replay calls, when a row is marked done/rescheduled/
 * failed, and that failures are audited — is pinned exactly.
 * Transaction-joining of the recording insert (rollback leaves no
 * row) is structural: the service has no transaction annotation
 * and writes through the caller's transaction.
 */
class SlaPendingSignalTest {

    private static final Instant NOW = Instant.parse("2026-12-14T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private SlaPendingSignalSweeper sweeper(
            SlaPendingSignalRepository signals, SlaRuntimeService runtime,
            MlEscalationActionListener actions, SlaAuditWriter audit) {
        return new SlaPendingSignalSweeper(signals, runtime, actions, audit,
                CLOCK, true, 100, 10, 120, 30, 1800, 30, 90);
    }

    private SlaPendingSignalEntity completionSignal(long id, int attempts) {
        SlaPendingSignalEntity signal = new SlaPendingSignalEntity();
        signal.setTenantId("tenant-1");
        signal.setKind(SlaPendingSignalEntity.KIND_COMPLETION);
        signal.setDedupeKey(SlaPendingSignalService.completionDedupeKey(
                ScopeTypes.CASE, "case-1"));
        signal.setScopeType(ScopeTypes.CASE);
        signal.setScopeId("case-1");
        signal.setActor("alice");
        signal.setClockLevel(MlConstants.LEVEL_CASE);
        signal.setClockSubjectId("case-1");
        signal.setClockScopeKey("case:case-1");
        signal.setClockOutcome(MlConstants.STATE_COMPLETED);
        signal.setState(SlaPendingSignalEntity.STATE_PENDING);
        signal.setAttempts(attempts);
        signal.setNextAttemptAt(NOW.minusSeconds(1));
        signal.setCreatedAt(NOW.minusSeconds(3600));
        signal.setUpdatedAt(NOW.minusSeconds(3600));
        setId(signal, id);
        return signal;
    }

    private SlaPendingSignalEntity escalationSignal(long id, int attempts) {
        SlaPendingSignalEntity signal = new SlaPendingSignalEntity();
        signal.setTenantId("tenant-1");
        signal.setKind(SlaPendingSignalEntity.KIND_ESCALATION_ACTION);
        signal.setDedupeKey(SlaPendingSignalService.escalationDedupeKey(
                "tenant-1", "case-1", MlConstants.LEVEL_CASE, "case:case-1",
                MlConstants.MILESTONE_DEADLINE, "lead@example.com", "w42"));
        signal.setClockLevel(MlConstants.LEVEL_CASE);
        signal.setClockSubjectId("case-1");
        signal.setClockScopeKey("case:case-1");
        signal.setClockId(7L);
        signal.setTaskId("task-1");
        signal.setMilestone(MlConstants.MILESTONE_DEADLINE);
        signal.setAction(MlConstants.ACTION_NOTIFY);
        signal.setRecipient("lead@example.com");
        signal.setWindowKey("w42");
        signal.setOccurredAt(NOW.minusSeconds(3600));
        signal.setState(SlaPendingSignalEntity.STATE_PENDING);
        signal.setAttempts(attempts);
        signal.setNextAttemptAt(NOW.minusSeconds(1));
        signal.setCreatedAt(NOW.minusSeconds(3600));
        signal.setUpdatedAt(NOW.minusSeconds(3600));
        setId(signal, id);
        return signal;
    }

    private static void setId(SlaPendingSignalEntity signal, long id) {
        try {
            var field = SlaPendingSignalEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(signal, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------
    // Recording
    // ---------------------------------------------------------------

    @Test
    void recordCompletionWritesPendingRowWithStaleThreshold() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        when(signals.existsByDedupeKey(any())).thenReturn(false);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);

        String dedupeKey = service.recordCompletion("tenant-1",
                ScopeTypes.CASE, "case-1", "alice", MlConstants.LEVEL_CASE,
                "case-1", "case:case-1", MlConstants.STATE_COMPLETED);

        ArgumentCaptor<SlaPendingSignalEntity> saved =
                ArgumentCaptor.forClass(SlaPendingSignalEntity.class);
        verify(signals).saveAndFlush(saved.capture());
        SlaPendingSignalEntity row = saved.getValue();
        assertThat(row.getKind())
                .isEqualTo(SlaPendingSignalEntity.KIND_COMPLETION);
        assertThat(row.getState())
                .isEqualTo(SlaPendingSignalEntity.STATE_PENDING);
        assertThat(row.getDedupeKey()).isEqualTo(dedupeKey);
        // Sweeper must not race the fast path for a fresh signal.
        assertThat(row.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(row.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void recordCompletionDuplicateIsNoOp() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        when(signals.existsByDedupeKey(any())).thenReturn(true);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);

        service.recordCompletion(null, ScopeTypes.TASK, "task-1", "alice",
                null, null, null, null);

        verify(signals, never()).saveAndFlush(any());
    }

    @Test
    void recordEscalationWritesRowKeyedByDedupeTuple() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        when(signals.existsByDedupeKey(any())).thenReturn(false);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);
        var event = new MlEscalationEvents.EscalationActionRequested(
                "tenant-1", 7L, "case-1", MlConstants.LEVEL_CASE,
                "case:case-1", "task-1", MlConstants.MILESTONE_DEADLINE,
                MlConstants.ACTION_NOTIFY, "lead@example.com", NOW, "w42",
                SlaPendingSignalService.escalationDedupeKey("tenant-1",
                        "case-1", MlConstants.LEVEL_CASE, "case:case-1",
                        MlConstants.MILESTONE_DEADLINE, "lead@example.com",
                        "w42"));

        service.recordEscalationAction(event);

        ArgumentCaptor<SlaPendingSignalEntity> saved =
                ArgumentCaptor.forClass(SlaPendingSignalEntity.class);
        verify(signals).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getKind())
                .isEqualTo(SlaPendingSignalEntity.KIND_ESCALATION_ACTION);
        assertThat(saved.getValue().getDedupeKey())
                .isEqualTo(event.dedupeKey());
        assertThat(saved.getValue().getWindowKey()).isEqualTo("w42");
    }

    @Test
    void recordEscalationWithoutWindowKeyIsNotTracked() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);

        service.recordEscalationAction(
                new MlEscalationEvents.EscalationActionRequested(
                        "tenant-1", 7L, "case-1", MlConstants.LEVEL_CASE,
                        "case:case-1", null, MlConstants.MILESTONE_GOAL,
                        MlConstants.ACTION_NOTIFY, "lead@example.com", NOW,
                        null, null));

        verify(signals, never()).saveAndFlush(any());
    }

    @Test
    void dedupeKeysCannotCollideAcrossTuples() {
        // Separator-bearing parts must not alias a different tuple.
        assertThat(SlaPendingSignalService.completionDedupeKey("A|1:B", "C"))
                .isNotEqualTo(SlaPendingSignalService
                        .completionDedupeKey("A", "B|1:C"));
        assertThat(SlaPendingSignalService.escalationDedupeKey(
                "t", "s", "CASE", "k", "GOAL", "r", "w1"))
                .isNotEqualTo(SlaPendingSignalService.escalationDedupeKey(
                        "t", "s", "CASE", "k", "GOAL", "r", "w2"));
    }

    // ---------------------------------------------------------------
    // Sweeper replay
    // ---------------------------------------------------------------

    @Test
    void sweeperReplaysCompletionAndMarksDone() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaRuntimeService runtime = mock(SlaRuntimeService.class);
        SlaPendingSignalEntity signal = completionSignal(11L, 0);
        when(signals.findDue(eq(SlaPendingSignalEntity.STATE_PENDING),
                eq(NOW), any(Pageable.class))).thenReturn(List.of(signal));
        when(signals.claim(eq(11L), any(), eq(NOW), eq(NOW.plusSeconds(120))))
                .thenReturn(1);
        when(signals.markDoneClaimed(eq(11L), any(), any(),
                eq(NOW.plusSeconds(120)), eq(NOW))).thenReturn(1);

        int replayed = sweeper(signals, runtime,
                mock(MlEscalationActionListener.class),
                mock(SlaAuditWriter.class)).sweepAt(NOW);

        assertThat(replayed).isEqualTo(1);
        verify(runtime).onScopeCompleted(ScopeTypes.CASE, "case-1", "alice",
                MlConstants.LEVEL_CASE, "case-1", "case:case-1",
                MlConstants.STATE_COMPLETED);
    }

    @Test
    void sweeperLosingClaimDoesNotReplay() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaRuntimeService runtime = mock(SlaRuntimeService.class);
        when(signals.findDue(any(), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(completionSignal(11L, 0)));
        when(signals.claim(eq(11L), any(), eq(NOW), any())).thenReturn(0);

        int replayed = sweeper(signals, runtime,
                mock(MlEscalationActionListener.class),
                mock(SlaAuditWriter.class)).sweepAt(NOW);

        assertThat(replayed).isZero();
        verify(runtime, never()).onScopeCompleted(any(), any(), any(),
                any(), any(), any(), any());
    }

    @Test
    void sweeperClaimLeaseAnchoredAtClaimTimeNotSweepStart() {
        // Adversarial (integrator probe): the batch aged 300s
        // before reaching this row (lease is 120s). Anchoring the
        // lease at sweep start would claim with an already-expired
        // lease and let a second node replay concurrently.
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaRuntimeService runtime = mock(SlaRuntimeService.class);
        Instant claimTime = NOW.plusSeconds(300);
        when(signals.findDue(any(), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(completionSignal(11L, 0)));
        when(signals.claim(eq(11L), any(), eq(claimTime),
                eq(claimTime.plusSeconds(120)))).thenReturn(1);
        when(signals.markDoneClaimed(eq(11L), any(), any(),
                eq(claimTime.plusSeconds(120)), any())).thenReturn(1);

        int replayed = new SlaPendingSignalSweeper(signals, runtime,
                mock(MlEscalationActionListener.class),
                mock(SlaAuditWriter.class),
                Clock.fixed(claimTime, ZoneOffset.UTC),
                true, 100, 10, 120, 30, 1800, 30, 90).sweepAt(NOW);

        assertThat(replayed).isEqualTo(1);
        verify(signals).claim(eq(11L), any(), eq(claimTime),
                eq(claimTime.plusSeconds(120)));
    }

    @Test
    void sweeperReplaysEscalationActionOnce() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        MlEscalationActionListener actions =
                mock(MlEscalationActionListener.class);
        SlaPendingSignalEntity signal = escalationSignal(12L, 0);
        when(signals.findDue(any(), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(signal));
        when(signals.claim(eq(12L), any(), eq(NOW), any())).thenReturn(1);
        when(signals.markDoneClaimed(eq(12L), any(), any(), any(), any()))
                .thenReturn(1);

        int replayed = sweeper(signals, mock(SlaRuntimeService.class),
                actions, mock(SlaAuditWriter.class)).sweepAt(NOW);

        assertThat(replayed).isEqualTo(1);
        ArgumentCaptor<MlEscalationEvents.EscalationActionRequested> event =
                ArgumentCaptor.forClass(
                        MlEscalationEvents.EscalationActionRequested.class);
        verify(actions).execute(event.capture());
        assertThat(event.getValue().dedupeKey())
                .isEqualTo(signal.getDedupeKey());
        assertThat(event.getValue().recipient())
                .isEqualTo("lead@example.com");
        assertThat(event.getValue().windowKey()).isEqualTo("w42");
    }

    @Test
    void replayFailureReschedulesWithExponentialBackoff() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaRuntimeService runtime = mock(SlaRuntimeService.class);
        doThrow(new IllegalStateException("ml exit wedged"))
                .when(runtime).onScopeCompleted(any(), any(), any(),
                        any(), any(), any(), any());
        // Third failure (attempts 2 -> 3): backoff 30s * 4 = 120s.
        when(signals.findDue(any(), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(completionSignal(11L, 2)));
        when(signals.claim(eq(11L), any(), eq(NOW), any())).thenReturn(1);
        when(signals.rescheduleClaimed(eq(11L), any(), any(), eq(3),
                eq(NOW.plusSeconds(120)), any(), eq(NOW))).thenReturn(1);

        int replayed = sweeper(signals, runtime,
                mock(MlEscalationActionListener.class),
                mock(SlaAuditWriter.class)).sweepAt(NOW);

        assertThat(replayed).isZero();
        verify(signals).rescheduleClaimed(eq(11L), any(), any(), eq(3),
                eq(NOW.plusSeconds(120)),
                eq("IllegalStateException: ml exit wedged"), eq(NOW));
        verify(signals, never()).markFailedClaimed(any(), any(), any(),
                any(), anyInt(), any(), any());
    }

    @Test
    void replayExhaustingAttemptsMarksFailedAndAudits() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaRuntimeService runtime = mock(SlaRuntimeService.class);
        SlaAuditWriter audit = mock(SlaAuditWriter.class);
        doThrow(new IllegalStateException("still wedged"))
                .when(runtime).onScopeCompleted(any(), any(), any(),
                        any(), any(), any(), any());
        when(signals.findDue(any(), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(completionSignal(11L, 9)));
        when(signals.claim(eq(11L), any(), eq(NOW), any())).thenReturn(1);
        when(signals.markFailedClaimed(eq(11L), any(), any(), any(), eq(10),
                any(), eq(NOW))).thenReturn(1);

        sweeper(signals, runtime, mock(MlEscalationActionListener.class),
                audit).sweepAt(NOW);

        verify(signals).markFailedClaimed(eq(11L), any(),
                eq(SlaPendingSignalEntity.STATE_FAILED), any(), eq(10),
                eq("IllegalStateException: still wedged"), eq(NOW));
        ArgumentCaptor<SlaAuditEntity> audited =
                ArgumentCaptor.forClass(SlaAuditEntity.class);
        verify(audit).record(audited.capture());
        assertThat(audited.getValue().getEventType())
                .isEqualTo(AuditEventTypes.PENDING_SIGNAL_FAILED);
        assertThat(audited.getValue().getDetail()).contains("attempts=10");
    }

    @Test
    void sweeperCleansDoneRowsPastRetention() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        when(signals.findDue(any(), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of());

        sweeper(signals, mock(SlaRuntimeService.class),
                mock(MlEscalationActionListener.class),
                mock(SlaAuditWriter.class)).sweepAt(NOW);

        verify(signals).deleteDoneBefore(
                eq(SlaPendingSignalEntity.STATE_DONE),
                eq(NOW.minusSeconds(30L * 24 * 3600)));
        // FAILED rows get the longer operator-requeue window.
        verify(signals).deleteFailedBefore(
                eq(SlaPendingSignalEntity.STATE_FAILED),
                eq(NOW.minusSeconds(90L * 24 * 3600)));
    }

    // ---------------------------------------------------------------
    // Escalation fast path
    // ---------------------------------------------------------------

    private MlEscalationActionListener escalationListener(
            SlaNotificationSender sender, AuditTrail audit,
            ApplicationEventPublisher publisher,
            SlaPendingSignalService pending) {
        when(pending.claimFastPath(any())).thenReturn(
                new SlaPendingSignalService.Claim(
                        SlaPendingSignalService.ClaimStatus.CLAIMED,
                        "dedupe-1", NOW.plusSeconds(120)));
        return new MlEscalationActionListener(sender, audit,
                mock(OrgDirectory.class), publisher, pending);
    }

    private MlEscalationEvents.EscalationActionRequested notifyEvent() {
        return new MlEscalationEvents.EscalationActionRequested(
                "tenant-1", 7L, "case-1", MlConstants.LEVEL_CASE,
                "case:case-1", "task-1", MlConstants.MILESTONE_DEADLINE,
                MlConstants.ACTION_NOTIFY, "lead@example.com", NOW, "w42",
                "dedupe-1");
    }

    @Test
    void escalationFastPathMarksDoneOnSuccess() {
        SlaNotificationSender sender = mock(SlaNotificationSender.class);
        SlaPendingSignalService pending = mock(SlaPendingSignalService.class);

        escalationListener(sender, mock(AuditTrail.class),
                mock(ApplicationEventPublisher.class), pending)
                .onEscalationAction(notifyEvent());

        verify(sender).sendEmail(eq("tenant-1"), eq(null),
                eq(List.of("lead@example.com")), eq(List.of()),
                any(), any(), eq("text/plain"));
        verify(pending).claimFastPath("dedupe-1");
        verify(pending).markDoneClaimed(any(
                SlaPendingSignalService.Claim.class));
        verify(pending, never()).releaseClaim(any());
    }

    @Test
    void escalationFastPathLosingClaimStandsDown() {
        SlaNotificationSender sender = mock(SlaNotificationSender.class);
        SlaPendingSignalService pending =
                mock(SlaPendingSignalService.class);
        when(pending.claimFastPath("dedupe-1")).thenReturn(
                new SlaPendingSignalService.Claim(
                        SlaPendingSignalService.ClaimStatus
                                .CLAIMED_BY_OTHER,
                        "dedupe-1", null));
        AuditTrail audit = mock(AuditTrail.class);

        new MlEscalationActionListener(sender, audit,
                mock(OrgDirectory.class),
                mock(ApplicationEventPublisher.class), pending)
                .onEscalationAction(notifyEvent());

        // Sweeper owns the signal: no duplicate effect, no
        // mark-done stealing its outcome, suppression audited.
        verify(sender, never()).sendEmail(any(), any(), any(), any(),
                any(), any(), any());
        verify(pending, never()).markDoneClaimed(any());
        ArgumentCaptor<AuditTrail.AuditEvent> captor =
                ArgumentCaptor.forClass(AuditTrail.AuditEvent.class);
        verify(audit).record(captor.capture());
        assertThat(captor.getValue().detail())
                .contains("duplicateSuppressed")
                .contains("CLAIMED_BY_OTHER");
    }

    @Test
    void claimFastPathDistinguishesSettledClaimedAndAbsent() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);
        when(signals.claimByDedupeKey(any(), any(), eq(NOW),
                eq(NOW.plusSeconds(120)))).thenReturn(0);
        when(signals.findStateByDedupeKey("dedupe-done"))
                .thenReturn(Optional.of(
                        SlaPendingSignalEntity.STATE_DONE));
        when(signals.findStateByDedupeKey("dedupe-live"))
                .thenReturn(Optional.of(
                        SlaPendingSignalEntity.STATE_PENDING));
        when(signals.findStateByDedupeKey("dedupe-absent"))
                .thenReturn(Optional.empty());

        assertThat(service.claimFastPath("dedupe-done").status())
                .isEqualTo(SlaPendingSignalService.ClaimStatus
                        .ALREADY_SETTLED);
        assertThat(service.claimFastPath("dedupe-live").status())
                .isEqualTo(SlaPendingSignalService.ClaimStatus
                        .CLAIMED_BY_OTHER);
        assertThat(service.claimFastPath("dedupe-absent").status())
                .isEqualTo(SlaPendingSignalService.ClaimStatus
                        .UNTRACKED);
        assertThat(service.claimFastPath(null).mayExecute()).isTrue();
    }

    @Test
    void claimFastPathWinsLeaseAndFencesFinalisation() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);
        when(signals.claimByDedupeKey(eq("dedupe-1"), any(), eq(NOW),
                eq(NOW.plusSeconds(120)))).thenReturn(1);

        SlaPendingSignalService.Claim claim =
                service.claimFastPath("dedupe-1");
        service.markDoneClaimed(claim);
        service.releaseClaim(claim);

        assertThat(claim.mayExecute()).isTrue();
        verify(signals).markDoneClaimedByDedupeKey(eq("dedupe-1"),
                any(), any(), eq(NOW.plusSeconds(120)), eq(NOW));
        verify(signals).releaseClaimByDedupeKey(eq("dedupe-1"), any(),
                eq(NOW.plusSeconds(120)), eq(NOW));
    }

    @Test
    void escalationFastPathFailureLeavesSignalPending() {
        SlaNotificationSender sender = mock(SlaNotificationSender.class);
        doThrow(new IllegalStateException("smtp down")).when(sender)
                .sendEmail(any(), any(), any(), any(), any(), any(), any());
        SlaPendingSignalService pending = mock(SlaPendingSignalService.class);
        AuditTrail audit = mock(AuditTrail.class);

        escalationListener(sender, audit,
                mock(ApplicationEventPublisher.class), pending)
                .onEscalationAction(notifyEvent());

        // Not marked done and the claim is released: the sweeper
        // replays it at the stale threshold (at-least-once).
        verify(pending, never()).markDoneClaimed(any());
        verify(pending).releaseClaim(any(
                SlaPendingSignalService.Claim.class));
        verify(audit).record(any(AuditTrail.AuditEvent.class));
    }

    @Test
    void escalationReassignPublishesAssignmentWithDedupeKey() {
        ApplicationEventPublisher publisher =
                mock(ApplicationEventPublisher.class);
        SlaPendingSignalService pending = mock(SlaPendingSignalService.class);
        var event = new MlEscalationEvents.EscalationActionRequested(
                "tenant-1", 7L, "case-1", MlConstants.LEVEL_STEP,
                "step:task-1", "task-1", MlConstants.MILESTONE_DEADLINE,
                MlConstants.ACTION_REASSIGN, "lead-1", NOW, "w42",
                "dedupe-2");

        escalationListener(mock(SlaNotificationSender.class),
                mock(AuditTrail.class), publisher, pending)
                .onEscalationAction(event);

        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(published.capture());
        var assignment = (MlEscalationEvents.AssignmentActionRequested)
                published.getValue();
        assertThat(assignment.dedupeKey()).isEqualTo("dedupe-2");
        assertThat(assignment.action()).isEqualTo(MlConstants.ACTION_REASSIGN);
        verify(pending).markDoneClaimed(any(
                SlaPendingSignalService.Claim.class));
    }

    // ---------------------------------------------------------------
    // F-QA-6 payload overflow: truncate + hashed dedupe
    // ---------------------------------------------------------------

    @Test
    void recordOversizedPayloadTruncatesAndHashesDedupeKey() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        when(signals.existsByDedupeKey(any())).thenReturn(false);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);
        String longId = "x".repeat(300);

        String dedupeKey = service.recordCompletion("t".repeat(200),
                ScopeTypes.CASE, longId, "a".repeat(300),
                MlConstants.LEVEL_CASE, longId, "s".repeat(300),
                MlConstants.STATE_COMPLETED);

        ArgumentCaptor<SlaPendingSignalEntity> saved =
                ArgumentCaptor.forClass(SlaPendingSignalEntity.class);
        verify(signals).saveAndFlush(saved.capture());
        SlaPendingSignalEntity row = saved.getValue();
        assertThat(row.getTenantId()).hasSize(128);
        assertThat(row.getScopeId()).hasSize(256);
        assertThat(row.getActor()).hasSize(256);
        assertThat(row.getClockSubjectId()).hasSize(256);
        assertThat(row.getClockScopeKey()).hasSize(256);
        assertThat(row.getDedupeKey()).isEqualTo(dedupeKey)
                .hasSizeLessThanOrEqualTo(1024)
                .contains("|sha256:");
        // Deterministic: recording / mark-done compute the same key,
        // and a tuple differing only past the truncation point does
        // not alias (hash over the full canonical key).
        assertThat(SlaPendingSignalService.completionDedupeKey(
                ScopeTypes.CASE, longId)).isEqualTo(dedupeKey);
        assertThat(SlaPendingSignalService.completionDedupeKey(
                ScopeTypes.CASE, "x".repeat(299) + "y"))
                .isNotEqualTo(dedupeKey);
    }

    @Test
    void recordOversizedEscalationTruncatesAndHashesDedupeKey() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        when(signals.existsByDedupeKey(any())).thenReturn(false);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);
        String subject = "s".repeat(300);
        String scope = "k".repeat(300);
        String recipient = "r".repeat(300);
        String window = "w".repeat(200);
        String dedupeKey = SlaPendingSignalService.escalationDedupeKey(
                "tenant-1", subject, MlConstants.LEVEL_CASE, scope,
                MlConstants.MILESTONE_DEADLINE, recipient, window);
        var event = new MlEscalationEvents.EscalationActionRequested(
                "tenant-1", 7L, subject, MlConstants.LEVEL_CASE, scope,
                "task-1", MlConstants.MILESTONE_DEADLINE,
                MlConstants.ACTION_NOTIFY, recipient, NOW, window,
                dedupeKey);

        service.recordEscalationAction(event);

        ArgumentCaptor<SlaPendingSignalEntity> saved =
                ArgumentCaptor.forClass(SlaPendingSignalEntity.class);
        verify(signals).saveAndFlush(saved.capture());
        SlaPendingSignalEntity row = saved.getValue();
        assertThat(row.getClockSubjectId()).hasSize(256);
        assertThat(row.getClockScopeKey()).hasSize(256);
        assertThat(row.getRecipient()).hasSize(256);
        assertThat(row.getWindowKey()).hasSize(128);
        assertThat(row.getDedupeKey()).isEqualTo(dedupeKey)
                .hasSizeLessThanOrEqualTo(1024)
                .contains("|sha256:");
    }

    @Test
    void markDoneBoundsOversizedCanonicalKey() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaPendingSignalService service =
                new SlaPendingSignalService(signals, CLOCK, 60);
        String longId = "x".repeat(1100);
        String canonical = SlaPendingSignalEntity.KIND_COMPLETION
                + "|" + ScopeTypes.CASE.length() + ":" + ScopeTypes.CASE
                + "|" + longId.length() + ":" + longId;

        service.markDone(canonical);

        verify(signals).markDoneByDedupeKey(
                eq(SlaPendingSignalService.completionDedupeKey(
                        ScopeTypes.CASE, longId)),
                any(), any(), eq(NOW));
    }

    // ---------------------------------------------------------------
    // F-QA-3 directory transient vs terminal recipient
    // ---------------------------------------------------------------

    private MlEscalationActionListener notifyListener(
            OrgDirectory org, SlaNotificationSender sender,
            AuditTrail audit) {
        SlaPendingSignalService pending =
                mock(SlaPendingSignalService.class);
        when(pending.claimFastPath(any())).thenReturn(
                new SlaPendingSignalService.Claim(
                        SlaPendingSignalService.ClaimStatus.CLAIMED,
                        "dedupe-1", NOW.plusSeconds(120)));
        return new MlEscalationActionListener(sender, audit, org,
                mock(ApplicationEventPublisher.class), pending);
    }

    private MlEscalationEvents.EscalationActionRequested userNotifyEvent() {
        return new MlEscalationEvents.EscalationActionRequested(
                "tenant-1", 7L, "case-1", MlConstants.LEVEL_CASE,
                "case:case-1", "task-1", MlConstants.MILESTONE_DEADLINE,
                MlConstants.ACTION_NOTIFY, "lead-1", NOW, "w42",
                "dedupe-3");
    }

    @Test
    void notifyDirectoryTransientFailurePropagatesForReplay() {
        OrgDirectory org = mock(OrgDirectory.class);
        when(org.getUser("tenant-1", "lead-1"))
                .thenThrow(new IllegalStateException("org directory down"));
        SlaNotificationSender sender = mock(SlaNotificationSender.class);

        assertThatThrownBy(() -> notifyListener(org, sender,
                mock(AuditTrail.class)).execute(userNotifyEvent()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("org directory down");
        verify(sender, never()).sendEmail(any(), any(), any(), any(),
                any(), any(), any());
    }

    @Test
    void notifyRecipientNotFoundIsTerminalUndeliverable() {
        OrgDirectory org = mock(OrgDirectory.class);
        when(org.getUser("tenant-1", "lead-1"))
                .thenThrow(OrgException.notFound("User not found: lead-1"));
        SlaNotificationSender sender = mock(SlaNotificationSender.class);
        AuditTrail audit = mock(AuditTrail.class);

        // No throw: terminal outcome, pending signal marks DONE.
        notifyListener(org, sender, audit).execute(userNotifyEvent());

        verify(sender, never()).sendEmail(any(), any(), any(), any(),
                any(), any(), any());
        ArgumentCaptor<AuditTrail.AuditEvent> audited =
                ArgumentCaptor.forClass(AuditTrail.AuditEvent.class);
        verify(audit).record(audited.capture());
        assertThat(audited.getValue().detail())
                .contains("notifyUndeliverable");
    }

    @Test
    void notifyInactiveRecipientIsTerminalUndeliverable() {
        OrgDirectory org = mock(OrgDirectory.class);
        when(org.getUser("tenant-1", "lead-1")).thenReturn(
                new OrgModels.UserView(1L, "tenant-1", "lead-1", "Lead",
                        "Lead", "lead@example.com", null, null, null,
                        List.of(), null, null, null, false));
        SlaNotificationSender sender = mock(SlaNotificationSender.class);

        notifyListener(org, sender, mock(AuditTrail.class))
                .execute(userNotifyEvent());

        verify(sender, never()).sendEmail(any(), any(), any(), any(),
                any(), any(), any());
    }

    // ---------------------------------------------------------------
    // F-QA-5 FAILED requeue + backlog log
    // ---------------------------------------------------------------

    private SlaPendingSignalEntity failedSignal(long id) {
        SlaPendingSignalEntity signal = escalationSignal(id, 10);
        signal.setState(SlaPendingSignalEntity.STATE_FAILED);
        signal.setLastError("IllegalStateException: wedged");
        return signal;
    }

    @Test
    void requeueFailedResetsToPendingAndAudits() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaAuditWriter audit = mock(SlaAuditWriter.class);
        when(signals.findById(12L))
                .thenReturn(Optional.of(failedSignal(12L)));
        when(signals.requeueFailed(eq(12L), eq("tenant-1"),
                eq(SlaPendingSignalEntity.STATE_FAILED),
                eq(SlaPendingSignalEntity.STATE_PENDING), eq(NOW)))
                .thenReturn(1);

        var view = new SlaPendingSignalOpsService(signals, audit, CLOCK)
                .requeueFailed("tenant-1", 12L, "operator-1");

        assertThat(view.state())
                .isEqualTo(SlaPendingSignalEntity.STATE_PENDING);
        assertThat(view.nextAttemptAt()).isEqualTo(NOW);
        ArgumentCaptor<SlaAuditEntity> audited =
                ArgumentCaptor.forClass(SlaAuditEntity.class);
        verify(audit).record(audited.capture());
        assertThat(audited.getValue().getEventType())
                .isEqualTo(AuditEventTypes.PENDING_SIGNAL_REQUEUED);
        assertThat(audited.getValue().getActor()).isEqualTo("operator-1");
        assertThat(audited.getValue().getDetail())
                .contains("pendingSignalId=12");
    }

    @Test
    void requeueFailedRejectsOtherTenantAndNonFailed() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaPendingSignalOpsService ops = new SlaPendingSignalOpsService(
                signals, mock(SlaAuditWriter.class), CLOCK);
        when(signals.findById(12L))
                .thenReturn(Optional.of(failedSignal(12L)));
        when(signals.findById(13L))
                .thenReturn(Optional.of(escalationSignal(13L, 0)));

        assertThatThrownBy(() -> ops.requeueFailed("other-tenant", 12L,
                "operator-1")).isInstanceOf(SlaException.class)
                .hasMessageContaining("not found");
        assertThatThrownBy(() -> ops.requeueFailed("tenant-1", 13L,
                "operator-1")).isInstanceOf(SlaException.class)
                .hasMessageContaining("only FAILED");
        verify(signals, never()).requeueFailed(any(), any(), any(), any(),
                any());
    }

    @Test
    void listFailedIsTenantScopedAndFlattensError() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        SlaPendingSignalEntity row = failedSignal(12L);
        row.setAttempts(5);
        row.setLastError("IllegalStateException: wedged\n"
                + "x".repeat(300));
        row.setUpdatedAt(NOW);
        when(signals.findByTenantIdAndStateOrderByUpdatedAtDescIdDesc(
                eq("tenant-1"),
                eq(SlaPendingSignalEntity.STATE_FAILED), any()))
                .thenReturn(List.of(row));

        var views = new SlaPendingSignalOpsService(signals,
                mock(SlaAuditWriter.class), CLOCK)
                .listFailed("tenant-1", 5000);

        assertThat(views).hasSize(1);
        assertThat(views.get(0).id()).isEqualTo(12L);
        assertThat(views.get(0).attempts()).isEqualTo(5);
        assertThat(views.get(0).lastError())
                .doesNotContain("\n").endsWith("…");
        assertThat(views.get(0).lastError().length())
                .isLessThanOrEqualTo(201);
        ArgumentCaptor<Pageable> page =
                ArgumentCaptor.forClass(Pageable.class);
        verify(signals)
                .findByTenantIdAndStateOrderByUpdatedAtDescIdDesc(
                        eq("tenant-1"),
                        eq(SlaPendingSignalEntity.STATE_FAILED),
                        page.capture());
        assertThat(page.getValue().getPageSize()).isEqualTo(100);
    }

    @Test
    void backlogLogDoesNotRepeatStandingFailedCount() {
        SlaPendingSignalRepository signals =
                mock(SlaPendingSignalRepository.class);
        when(signals.findDue(any(), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of());
        when(signals.countByState(SlaPendingSignalEntity.STATE_PENDING))
                .thenReturn(0L);
        when(signals.countByState(SlaPendingSignalEntity.STATE_FAILED))
                .thenReturn(3L, 3L, 4L);
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
                .getLogger(SlaPendingSignalSweeper.class);
        var appender = new ch.qos.logback.core.read.ListAppender<
                ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            SlaPendingSignalSweeper sweeper = sweeper(signals,
                    mock(SlaRuntimeService.class),
                    mock(MlEscalationActionListener.class),
                    mock(SlaAuditWriter.class));
            sweeper.sweepAt(NOW);
            sweeper.sweepAt(NOW);
            long backlogLogs = appender.list.stream()
                    .filter(e -> e.getFormattedMessage()
                            .startsWith("Pending signals:"))
                    .count();
            assertThat(backlogLogs).isEqualTo(1);
            // A changed FAILED count is reported again.
            sweeper.sweepAt(NOW);
            backlogLogs = appender.list.stream()
                    .filter(e -> e.getFormattedMessage()
                            .startsWith("Pending signals:"))
                    .count();
            assertThat(backlogLogs).isEqualTo(2);
        } finally {
            logger.detachAppender(appender);
        }
    }
}
