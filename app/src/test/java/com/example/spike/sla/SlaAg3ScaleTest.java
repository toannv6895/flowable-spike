package com.example.spike.sla;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;

import com.example.spike.org.application.OrgDirectoryService;
import com.example.spike.audit.application.UnifiedAuditService;
import com.example.spike.sla.application.BusinessCalendarEngine;
import com.example.spike.sla.application.SlaDashboardService;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.infrastructure.persistence.HolidayCalendarRepository;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.multilevel.application.MlCalendarResolver;
import com.example.spike.sla.multilevel.application.MlClockService;
import com.example.spike.sla.multilevel.application.MlReportService;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.multilevel.persistence.MlClockEntity;
import com.example.spike.sla.multilevel.persistence.MlClockRepository;
import com.example.spike.sla.multilevel.persistence.MlEventRepository;
import com.example.spike.sla.multilevel.persistence.MlNotificationRepository;
import com.example.spike.sla.multilevel.persistence.MlOverrideEntity;
import com.example.spike.sla.multilevel.persistence.MlOverrideRepository;
import com.example.spike.sla.multilevel.persistence.MlPauseEntity;
import com.example.spike.sla.multilevel.persistence.MlPauseRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;

/**
 * AG-3 regression: tenant-wide SLA reads are DB-capped with an exact
 * {@code scanTruncated} flag, and the multilevel clock list loads
 * pauses + pending overrides in batch (no per-clock N+1).
 */
class SlaAg3ScaleTest {

    private static final String TENANT = "ag3-tenant";
    private static final Instant NOW = Instant.parse("2026-12-22T03:00:00Z");

    @Test
    void dashboardCapsScanAndFlagsTruncationExactly() {
        SlaInstanceRepository instances = mock(SlaInstanceRepository.class);
        SlaAuditRepository audit = mock(SlaAuditRepository.class);
        SlaInstanceEntity row = mock(SlaInstanceEntity.class);
        when(row.getId()).thenReturn(1L);
        when(row.getDefinitionKey()).thenReturn("loanSla");
        when(row.getScopeType()).thenReturn("CASE");
        when(row.getState()).thenReturn(InstanceStates.ACTIVE);
        when(audit.findByTenantIdAndEventTypeInOrderByIdDesc(
                eq(TENANT), anyList(), any(Pageable.class)))
                .thenReturn(List.of());
        SlaDashboardService service = new SlaDashboardService(instances, audit);

        when(instances.findByTenantIdOrderByIdDesc(eq(TENANT),
                any(Pageable.class))).thenReturn(Collections.nCopies(
                        SlaDashboardService.SCAN_CAP + 1, row));
        var truncated = service.dashboard(TENANT, 4, NOW);
        assertTrue(truncated.scanTruncated());
        assertEquals(SlaDashboardService.SCAN_CAP, truncated.kpis().total());

        ArgumentCaptor<Pageable> scanPage = ArgumentCaptor.forClass(Pageable.class);
        verify(instances).findByTenantIdOrderByIdDesc(eq(TENANT),
                scanPage.capture());
        assertEquals(SlaDashboardService.SCAN_CAP + 1,
                scanPage.getValue().getPageSize());
        ArgumentCaptor<Pageable> auditPage = ArgumentCaptor.forClass(Pageable.class);
        verify(audit).findByTenantIdAndEventTypeInOrderByIdDesc(
                eq(TENANT), anyList(), auditPage.capture());
        assertEquals(20, auditPage.getValue().getPageSize());

        // Exactly at the cap is not truncated (cap+1 probe row absent).
        when(instances.findByTenantIdOrderByIdDesc(eq(TENANT),
                any(Pageable.class))).thenReturn(Collections.nCopies(
                        SlaDashboardService.SCAN_CAP, row));
        assertFalse(service.dashboard(TENANT, 4, NOW).scanTruncated());
    }

    @Test
    void clockListBatchesPausesAndPendingOverrides() throws Exception {
        MlClockRepository clocks = mock(MlClockRepository.class);
        MlPauseRepository pauses = mock(MlPauseRepository.class);
        MlOverrideRepository overrides = mock(MlOverrideRepository.class);
        List<MlClockEntity> found = List.of(clock(1L), clock(2L), clock(3L));
        when(clocks.findByTenantIdOrderByIdAsc(eq(TENANT), any(Pageable.class)))
                .thenReturn(found);
        MlPauseEntity pause = new MlPauseEntity();
        pause.setTenantId(TENANT);
        pause.setClockId(1L);
        pause.setReasonCode(MlConstants.PAUSE_WAITING_CUSTOMER_INFO);
        pause.setStartedAt(NOW.minusSeconds(3600));
        pause.setEndedAt(NOW.minusSeconds(1800));
        when(pauses.findByTenantIdAndClockIdInOrderByIdAsc(
                eq(TENANT), anyCollection())).thenReturn(List.of(pause));
        MlOverrideEntity pending = new MlOverrideEntity();
        setId(pending, 31L);
        pending.setTenantId(TENANT);
        pending.setClockId(2L);
        pending.setState(MlConstants.OVERRIDE_PENDING);
        pending.setReason("waiting");
        pending.setRequestedBy("an");
        when(overrides.findByTenantIdAndClockIdInAndStateOrderByIdAsc(
                eq(TENANT), anyCollection(),
                eq(MlConstants.OVERRIDE_PENDING)))
                .thenReturn(List.of(pending));

        MlClockService service = new MlClockService(clocks,
                mock(MlEventRepository.class), pauses, overrides,
                mock(MlNotificationRepository.class),
                new BusinessCalendarEngine(),
                new MlCalendarResolver(mock(HolidayCalendarRepository.class)),
                mock(UnifiedAuditService.class),
                mock(com.example.spike.org.api.OrgDirectory.class),
                mock(ApplicationEventPublisher.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
        var page = service.listPage(TENANT, null, NOW);

        assertFalse(page.scanTruncated());
        assertEquals(3, page.clocks().size());
        assertEquals(1800, page.clocks().get(0).pauseBusinessSeconds());
        assertNull(page.clocks().get(0).pendingOverride());
        assertNotNull(page.clocks().get(1).pendingOverride());
        assertEquals(31L, page.clocks().get(1).pendingOverride().id());
        // Batch only: never the per-clock pause query (old 2N+1 path).
        verify(pauses, never()).findByTenantIdAndClockIdOrderByIdAsc(
                any(), any());
        verify(pauses).findByTenantIdAndClockIdInOrderByIdAsc(
                eq(TENANT), anyCollection());
        verify(overrides).findByTenantIdAndClockIdInAndStateOrderByIdAsc(
                eq(TENANT), anyCollection(),
                eq(MlConstants.OVERRIDE_PENDING));
        ArgumentCaptor<Pageable> scanPage = ArgumentCaptor.forClass(Pageable.class);
        verify(clocks).findByTenantIdOrderByIdAsc(eq(TENANT),
                scanPage.capture());
        assertEquals(MlConstants.SCAN_CAP + 1,
                scanPage.getValue().getPageSize());
    }

    @Test
    void reportCapsTenantWideScanAndFlagsTruncation() {
        MlClockRepository clocks = mock(MlClockRepository.class);
        MlPauseRepository pauses = mock(MlPauseRepository.class);
        MlClockEntity row = mock(MlClockEntity.class);
        when(row.getId()).thenReturn(1L);
        when(row.getTenantId()).thenReturn(TENANT);
        when(row.getSubjectId()).thenReturn("case-1");
        when(row.getLevel()).thenReturn(MlConstants.LEVEL_CASE);
        when(row.getScopeKey()).thenReturn("case");
        when(row.getState()).thenReturn(MlConstants.STATE_RUNNING);
        when(row.getStartAt()).thenReturn(NOW.minusSeconds(3600));
        when(row.getFirstStartAt()).thenReturn(NOW.minusSeconds(3600));
        when(row.getDeadlineAt()).thenReturn(NOW.plusSeconds(3600));
        when(clocks.findByTenantIdOrderByIdAsc(eq(TENANT), any(Pageable.class)))
                .thenReturn(Collections.nCopies(MlConstants.SCAN_CAP + 1, row));
        when(pauses.findByTenantIdAndClockIdInOrderByIdAsc(
                eq(TENANT), anyCollection())).thenReturn(List.of());
        MlReportService service = new MlReportService(clocks, pauses,
                mock(MlClockService.class),
                new MlCalendarResolver(mock(HolidayCalendarRepository.class)));

        var report = service.report(TENANT, null, NOW);
        assertTrue(report.scanTruncated());
        assertEquals(MlConstants.SCAN_CAP, report.levels().get(0).runs());
        ArgumentCaptor<Pageable> scanPage = ArgumentCaptor.forClass(Pageable.class);
        verify(clocks).findByTenantIdOrderByIdAsc(eq(TENANT),
                scanPage.capture());
        assertEquals(MlConstants.SCAN_CAP + 1,
                scanPage.getValue().getPageSize());
    }

    private MlClockEntity clock(long id) throws Exception {
        MlClockEntity clock = new MlClockEntity();
        setId(clock, id);
        clock.setTenantId(TENANT);
        clock.setSubjectId("case-" + id);
        clock.setLevel(MlConstants.LEVEL_CASE);
        clock.setScopeKey("case");
        clock.setRunNumber(1);
        clock.setState(MlConstants.STATE_RUNNING);
        clock.setAnchorType(MlConstants.ANCHOR_SELF);
        clock.setStartAt(NOW.minusSeconds(7200));
        clock.setEnteredAt(NOW.minusSeconds(7200));
        clock.setFirstStartAt(NOW.minusSeconds(7200));
        clock.setDeadlineMinutes(600);
        clock.setDeadlineAt(NOW.plusSeconds(8 * 3600));
        clock.setCalendarPreset("24_7");
        clock.setTimezone("Asia/Ho_Chi_Minh");
        return clock;
    }

    private void setId(Object entity, long id) throws Exception {
        Field field = entity.getClass().getDeclaredField("id");
        field.setAccessible(true);
        field.set(entity, id);
    }
}
