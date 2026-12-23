package com.example.spike.sla.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.multilevel.application.MlClockLifecycleFacade;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * S5 idempotency regressions (design §4.3.4): completion is
 * idempotent per half so pending-signal replay can finish the
 * multilevel exit after the classic half already committed — the
 * exact F-5-2 wedge (COMPLETED early-return + swallowed exit
 * failure = clock ACTIVE forever) must stay fixed.
 */
class SlaScopeCompletionIdempotencyTest {

    private static final Instant NOW = Instant.parse("2026-12-14T03:00:00Z");
    private static final Instant COMPLETED_AT =
            Instant.parse("2026-12-14T02:30:00Z");

    /** No-op transaction manager: unit tests pin handler logic, the
     *  REQUIRES_NEW boundary itself is Spring's. */
    private static PlatformTransactionManager noOpTxManager() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(
                    TransactionDefinition definition) {
                return mock(TransactionStatus.class);
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
    }

    private record Fixture(SlaRuntimeService runtime,
                           SlaInstanceRepository instances,
                           MlClockLifecycleFacade facade,
                           SlaAuditWriter auditWriter,
                           SlaActionExecutor actionExecutor,
                           SlaTimerScheduler timerScheduler) {
    }

    private Fixture fixture(SlaInstanceEntity instance) {
        SlaDefinitionService definitions = mock(SlaDefinitionService.class);
        SlaDefinition definition = mock(SlaDefinition.class);
        when(definition.safeCompletion()).thenReturn(List.of());
        when(definitions.fromJson(any())).thenReturn(definition);
        SlaInstanceRepository instances = mock(SlaInstanceRepository.class);
        when(instances.findFirstByScopeTypeAndScopeIdOrderByIdDesc(
                eq(ScopeTypes.CASE), eq("case-1")))
                .thenReturn(Optional.ofNullable(instance));
        MlClockLifecycleFacade facade = mock(MlClockLifecycleFacade.class);
        SlaAuditWriter auditWriter = mock(SlaAuditWriter.class);
        SlaActionExecutor actionExecutor = mock(SlaActionExecutor.class);
        SlaTimerScheduler timerScheduler = mock(SlaTimerScheduler.class);
        SlaRuntimeService runtime = new SlaRuntimeService(definitions,
                mock(HolidayCalendarService.class),
                new BusinessCalendarEngine(), actionExecutor,
                mock(SlaExpressionEvaluator.class), timerScheduler,
                instances, auditWriter, mock(TaskService.class),
                mock(CmmnTaskService.class), List.of(), facade,
                "Asia/Ho_Chi_Minh", Clock.fixed(NOW, ZoneOffset.UTC),
                noOpTxManager());
        return new Fixture(runtime, instances, facade, auditWriter,
                actionExecutor, timerScheduler);
    }

    private SlaInstanceEntity caseInstance(String state) {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId("tenant-1");
        instance.setScopeType(ScopeTypes.CASE);
        instance.setScopeId("case-1");
        instance.setState(state);
        return instance;
    }

    @Test
    void classicCompletedButMlExitFailedReplayClosesMlClock() {
        SlaInstanceEntity instance = caseInstance(InstanceStates.COMPLETED);
        instance.setCompletionActual(COMPLETED_AT);
        Fixture fixture = fixture(instance);

        fixture.runtime().onScopeCompleted(ScopeTypes.CASE, "case-1",
                "alice", MlConstants.LEVEL_CASE, "case-1", "case:case-1",
                MlConstants.STATE_COMPLETED);

        // ML half still runs on replay, at the original completion
        // instant; classic steps/timers are not re-run.
        verify(fixture.facade()).exitAll(eq("tenant-1"), eq("alice"),
                eq("case-1"), eq(MlConstants.STATE_COMPLETED),
                eq(COMPLETED_AT));
        verify(fixture.actionExecutor(), never()).executeStep(any(), any(),
                any(), any());
        verify(fixture.timerScheduler(), never()).cancelAll(any());
        verify(fixture.instances(), never()).save(any());
    }

    @Test
    void mlExitFailurePropagatesAndClassicStaysCompleted() {
        SlaInstanceEntity instance = caseInstance(InstanceStates.ACTIVE);
        Fixture fixture = fixture(instance);
        doThrow(new IllegalStateException("pause approver missing"))
                .when(fixture.facade()).exitAll(any(), any(), any(), any(),
                        any());

        assertThatThrownBy(() -> fixture.runtime().onScopeCompleted(
                ScopeTypes.CASE, "case-1", "alice"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pause approver missing");

        // Classic half committed independently: completed + stamped,
        // failure audited, and the caller (pending fast path /
        // sweeper) sees the exception so the signal stays PENDING.
        assertThat(instance.getState()).isEqualTo(InstanceStates.COMPLETED);
        assertThat(instance.getCompletionActual()).isEqualTo(NOW);
        ArgumentCaptor<SlaAuditEntity> audits =
                ArgumentCaptor.forClass(SlaAuditEntity.class);
        verify(fixture.auditWriter(), times(2)).record(audits.capture());
        assertThat(audits.getAllValues())
                .extracting(SlaAuditEntity::getEventType)
                .containsExactly(AuditEventTypes.COMPLETED,
                        AuditEventTypes.ACTION_FAILED);
    }

    @Test
    void replayAfterMlFailureDoesNotRerunClassicSteps() {
        SlaInstanceEntity instance = caseInstance(InstanceStates.ACTIVE);
        Fixture fixture = fixture(instance);
        doThrow(new IllegalStateException("transient"))
                .doReturn(List.of())
                .when(fixture.facade()).exitAll(any(), any(), any(), any(),
                        any());

        assertThatThrownBy(() -> fixture.runtime().onScopeCompleted(
                ScopeTypes.CASE, "case-1", "alice"))
                .isInstanceOf(IllegalStateException.class);
        // Sweeper replay: classic already COMPLETED, ML exit now
        // succeeds, handler returns normally -> signal DONE.
        fixture.runtime().onScopeCompleted(ScopeTypes.CASE, "case-1",
                "alice");

        verify(fixture.facade(), times(2)).exitAll(any(), any(), any(),
                any(), any());
        verify(fixture.instances(), times(1)).save(any());
        assertThat(instance.getCompletionActual()).isEqualTo(NOW);
    }

    @Test
    void noClassicInstanceStillExitsMlClock() {
        Fixture fixture = fixture(null);

        fixture.runtime().onScopeCompleted(ScopeTypes.CASE, "case-1",
                "alice", MlConstants.LEVEL_CASE, "case-1", "case:case-1",
                MlConstants.STATE_CANCELLED);

        verify(fixture.facade()).exitAll(eq("default"), eq("alice"),
                eq("case-1"), eq(MlConstants.STATE_CANCELLED), eq(NOW));
    }
}
