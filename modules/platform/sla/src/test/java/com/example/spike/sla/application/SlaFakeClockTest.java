package com.example.spike.sla.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.org.api.OrgDirectory;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.infrastructure.persistence.HolidayCalendarRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.multilevel.api.MlRequests;
import com.example.spike.sla.multilevel.application.MlCalendarResolver;
import com.example.spike.sla.multilevel.application.MlClockLifecycleFacade;
import com.example.spike.sla.multilevel.application.MlClockService;
import com.example.spike.sla.multilevel.persistence.MlClockEntity;
import com.example.spike.sla.multilevel.persistence.MlClockRepository;
import com.example.spike.sla.multilevel.persistence.MlEventRepository;
import com.example.spike.sla.multilevel.persistence.MlNotificationRepository;
import com.example.spike.sla.multilevel.persistence.MlOverrideRepository;
import com.example.spike.sla.multilevel.persistence.MlPauseRepository;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/**
 * S3 fake-clock behaviour: the two migrated hot-path services read
 * "now" from the injected {@code slaClock} bean, so a fixed clock
 * makes create stamps, the future-dated judgement and completion
 * instants deterministic — independent of the machine clock
 * running the test (FIXED is deliberately in the past relative to
 * any real run date after 2026-12-14).
 */
class SlaFakeClockTest {

    /** Monday 08:00 Asia/Ho_Chi_Minh. */
    private static final Instant FIXED =
            Instant.parse("2026-12-14T01:00:00Z");
    private static final String TENANT = "fake-clock-tenant";

    private MlClockService mlService(MlClockRepository clocks) {
        MlPauseRepository pauses = mock(MlPauseRepository.class);
        MlOverrideRepository overrides = mock(MlOverrideRepository.class);
        when(pauses.findByTenantIdAndClockIdOrderByIdAsc(any(), any()))
                .thenReturn(List.of());
        when(overrides.findByTenantIdAndClockIdInAndStateOrderByIdAsc(
                any(), anyCollection(), any())).thenReturn(List.of());
        return new MlClockService(clocks,
                mock(MlEventRepository.class), pauses, overrides,
                mock(MlNotificationRepository.class),
                new BusinessCalendarEngine(),
                new MlCalendarResolver(
                        mock(HolidayCalendarRepository.class)),
                mock(AuditTrail.class), mock(OrgDirectory.class),
                mock(ApplicationEventPublisher.class),
                Clock.fixed(FIXED, ZoneOffset.UTC));
    }

    private MlClockRepository emptyClocks() {
        MlClockRepository clocks = mock(MlClockRepository.class);
        when(clocks.findByTenantIdAndSubjectIdAndLevelAndScopeKeyOrderByRunNumberDesc(
                any(), any(), any(), any())).thenReturn(List.of());
        when(clocks.saveAndFlush(any())).thenAnswer(invocation -> {
            MlClockEntity entity = invocation.getArgument(0);
            setId(entity, 1L);
            return entity;
        });
        return clocks;
    }

    private static MlRequests.CreateClock createRequest(Instant occurredAt) {
        return new MlRequests.CreateClock(
                "case-1", null, null, MlConstants.LEVEL_CASE, "case",
                null, null, null, "540", null, null, null,
                "standard", "Asia/Ho_Chi_Minh", null, null, "lead",
                null, null, occurredAt);
    }

    @Test
    void createWithoutOccurredAtUsesInjectedClockForEveryStamp() {
        MlClockRepository clocks = emptyClocks();
        var view = mlService(clocks).create(TENANT, "alice",
                createRequest(null));

        assertThat(view.enteredAt()).isEqualTo(FIXED);
        assertThat(view.startAt()).isEqualTo(FIXED);
        ArgumentCaptor<MlClockEntity> saved =
                ArgumentCaptor.forClass(MlClockEntity.class);
        verify(clocks).saveAndFlush(saved.capture());
        // One instant for the whole create operation.
        assertThat(saved.getValue().getCreatedAt()).isEqualTo(FIXED);
        assertThat(saved.getValue().getUpdatedAt())
                .isEqualTo(saved.getValue().getCreatedAt());
    }

    @Test
    void futureJudgementUsesInjectedClockNotMachineClock() {
        MlClockService service = mlService(emptyClocks());
        // Six minutes past the fixed clock: beyond the five-minute
        // skew, so rejected even though it is long past on the
        // machine running this test.
        assertThatThrownBy(() -> service.create(TENANT, "alice",
                createRequest(FIXED.plusSeconds(6 * 60))))
                .isInstanceOf(SlaException.class)
                .hasMessageContaining("must not be in the future");
        // Four minutes past: inside the skew, accepted.
        var view = service.create(TENANT, "alice",
                createRequest(FIXED.plusSeconds(4 * 60)));
        assertThat(view.enteredAt()).isEqualTo(FIXED.plusSeconds(4 * 60));
    }

    @Test
    void completionActualAndMultilevelExitShareOneInstant() {
        SlaDefinitionService definitions = mock(SlaDefinitionService.class);
        SlaDefinition definition = mock(SlaDefinition.class);
        when(definition.safeCompletion()).thenReturn(List.of());
        when(definitions.fromJson(any())).thenReturn(definition);
        SlaInstanceRepository instances =
                mock(SlaInstanceRepository.class);
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId(TENANT);
        instance.setScopeType(ScopeTypes.CASE);
        instance.setScopeId("case-9");
        instance.setState(InstanceStates.ACTIVE);
        when(instances.findFirstByScopeTypeAndScopeIdOrderByIdDesc(
                eq(ScopeTypes.CASE), eq("case-9")))
                .thenReturn(Optional.of(instance));
        MlClockLifecycleFacade facade = mock(MlClockLifecycleFacade.class);

        SlaRuntimeService runtime = new SlaRuntimeService(definitions,
                mock(HolidayCalendarService.class),
                new BusinessCalendarEngine(),
                mock(SlaActionExecutor.class),
                mock(SlaExpressionEvaluator.class),
                mock(SlaTimerScheduler.class), instances,
                mock(SlaAuditWriter.class), mock(TaskService.class),
                mock(CmmnTaskService.class), List.of(), facade,
                "Asia/Ho_Chi_Minh",
                Clock.fixed(FIXED, ZoneOffset.UTC),
                mock(org.springframework.transaction.PlatformTransactionManager.class));

        runtime.onScopeCompleted(ScopeTypes.CASE, "case-9", "alice");

        assertThat(instance.getState())
                .isEqualTo(InstanceStates.COMPLETED);
        assertThat(instance.getCompletionActual()).isEqualTo(FIXED);
        verify(facade).exitAll(eq(TENANT), eq("alice"), eq("case-9"),
                eq(MlConstants.STATE_COMPLETED), eq(FIXED));
    }

    private static void setId(Object entity, long id) {
        try {
            Field field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
