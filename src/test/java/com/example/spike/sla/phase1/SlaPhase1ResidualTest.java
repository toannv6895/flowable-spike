package com.example.spike.sla.phase1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.platform.audit.quickwit.AuditSearchService;
import com.example.spike.platform.audit.quickwit.QuickwitProperties;
import com.example.spike.sla.application.BusinessCalendarEngine;
import com.example.spike.sla.application.HolidayCalendarService;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.phase1.application.SlaOverviewService;
import com.example.spike.sla.phase1.application.SlaRiskEventDetector;
import com.example.spike.sla.phase1.domain.RepeatingEscalationTemplate;
import com.example.spike.sla.phase1.domain.UrgencyRanking;
import com.example.spike.work.application.WorkTaskService;
import com.example.spike.work.domain.WorkException;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;

/**
 * Phase-1 residual regression: Work urgency sort + Get Next Work,
 * business-time percentiles with explicit denominators, at-risk /
 * breach event dedupe, Quickwit projection/fallback honesty, and
 * the templateKey blank-when-declared 422 carry-over.
 *
 * <p>Quickwit note: the projection contract is verified against a
 * mocked {@link AuditSearchService} (source/freshness/degraded
 * pass-through). No live Quickwit runs in this test environment, so
 * live-projection evidence is BLOCKED here and must be captured on
 * the AWS/EC2 stack where QUICKWIT_ENABLED=true.
 */
@SpringBootTest
class SlaPhase1ResidualTest {

    @Autowired
    private WorkTaskService workTasks;
    @Autowired
    private TaskService taskService;
    @Autowired
    private SlaInstanceRepository instanceRepository;

    // --- ranking rule (pure table) --------------------------------

    @Test
    void urgencyTieBreakIsCaseDeadlineThenImpactThenAge() {
        Instant t0 = Instant.parse("2026-12-22T00:00:00Z");
        // All saturated at 100: earliest case deadline wins; with no
        // case deadline, higher impact; then oldest.
        var lateCase = ranking("late-case", 100,
                t0.plus(2, ChronoUnit.DAYS), 90, t0);
        var earlyCase = ranking("early-case", 100,
                t0.plus(1, ChronoUnit.DAYS), 10, t0.plus(1,
                        ChronoUnit.HOURS));
        var noCaseHighImpact = ranking("no-case-high", 100, null, 80, t0);
        var noCaseLowImpactOld = ranking("no-case-low-old", 100, null,
                20, t0.minus(2, ChronoUnit.DAYS));
        var noCaseLowImpactNew = ranking("no-case-low-new", 100, null,
                20, t0);
        var suspended = new UrgencyRanking("suspended",
                UrgencyRanking.TIER_SUSPENDED, 100, List.of(), t0, t0,
                100, t0.minus(9, ChronoUnit.DAYS));
        var lower = ranking("lower", 40, t0, 100,
                t0.minus(9, ChronoUnit.DAYS));

        List<UrgencyRanking> rows = new ArrayList<>(List.of(lateCase,
                noCaseLowImpactNew, suspended, earlyCase, lower,
                noCaseHighImpact, noCaseLowImpactOld));
        rows.sort(UrgencyRanking.ORDER);
        assertEquals(List.of("early-case", "late-case", "no-case-high",
                        "no-case-low-old", "no-case-low-new", "lower",
                        "suspended"),
                rows.stream().map(UrgencyRanking::taskId).toList());
        assertTrue(earlyCase.reason().contains("urgency=100"));
        assertTrue(suspended.reason().contains("suspended"));
    }

    private UrgencyRanking ranking(String id, int urgency,
                                   Instant caseDeadline, int impact,
                                   Instant createdAt) {
        return new UrgencyRanking(id, UrgencyRanking.TIER_ACTIVE,
                urgency, List.of(), caseDeadline, caseDeadline, impact,
                createdAt);
    }

    // --- templateKey carry-over ------------------------------------

    @Test
    void declaredBlankTemplateKeyIs422ButOmittedDefaults() {
        SlaException blank = assertThrows(SlaException.class, () ->
                new RepeatingEscalationTemplate("  ", "completion", 4,
                        "hour", 5, 50, 10, null, null).expand());
        assertEquals(422, blank.getStatus());
        assertEquals("passed-deadline-r1",
                new RepeatingEscalationTemplate(null, "completion", 4,
                        "hour", 5, 50, 10, null, null).expand()
                        .get(0).stepId());
    }

    // --- business-time percentiles ---------------------------------

    @Test
    void businessPercentilesUseSnapshotCalendarAndShowDenominators() {
        ZoneId zone = ZoneId.of("Asia/Ho_Chi_Minh");
        // Standard preset: Mon-Fri 08:00-17:00. 2026-12-21 is Monday.
        Instant monday8 = ZonedDateTime.of(2026, 12, 21, 8, 0, 0, 0,
                zone).toInstant();
        List<SlaInstanceEntity> instances = new ArrayList<>();
        // Business completions 60/120/180/600 minutes from Mon 08:00.
        instances.add(completed(monday8,
                monday8.plus(60, ChronoUnit.MINUTES)));
        instances.add(completed(monday8,
                monday8.plus(120, ChronoUnit.MINUTES)));
        instances.add(completed(monday8,
                monday8.plus(180, ChronoUnit.MINUTES)));
        // 600 business minutes = Mon 540 + Tue 60 -> Tue 09:00 local.
        instances.add(completed(monday8, ZonedDateTime.of(2026, 12, 22,
                9, 0, 0, 0, zone).toInstant()));
        // No snapshot calendar: wall sample only, business-excluded.
        SlaInstanceEntity noCalendar = completed(monday8,
                monday8.plus(30, ChronoUnit.MINUTES));
        noCalendar.setDefinitionSnapshot("{}");
        instances.add(noCalendar);
        // Friday 16:00 -> Monday 09:00 local: 120 business minutes,
        // 3900 wall minutes (weekend must not count as work).
        SlaInstanceEntity weekend = completed(
                ZonedDateTime.of(2026, 12, 18, 16, 0, 0, 0, zone)
                        .toInstant(),
                ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, zone)
                        .toInstant());
        instances.add(weekend);

        var overview = overviewWith(instances,
                new AuditSearchService.SearchResult(List.of(), "postgres",
                        false, false), false)
                .overview("pct-tenant", 4, monday8);
        var completion = overview.completionDuration();
        assertEquals(6, completion.sampleCount());
        assertEquals(5, completion.businessSampleCount());
        assertEquals(1, completion.businessExcludedCount());
        // Business sorted: 60,120,120,180,600 (nearest-rank).
        assertEquals(Long.valueOf(120), completion.businessP50Minutes());
        assertEquals(Long.valueOf(600), completion.businessP95Minutes());
        assertEquals(Long.valueOf(600), completion.businessP99Minutes());
        // Wall sorted: 30,60,120,180,1500,3900.
        assertEquals(Long.valueOf(120), completion.p50Minutes());
        assertEquals(Long.valueOf(3900), completion.p95Minutes());
        assertEquals(Long.valueOf(3900), completion.p99Minutes());
    }

    private SlaInstanceEntity completed(Instant createdAt,
                                        Instant completionActual) {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId("pct-tenant");
        instance.setDefinitionKey("loanApplicationSLA");
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot("{\"key\":\"loanApplicationSLA\","
                + "\"businessCalendarType\":\"working_week\","
                + "\"businessCalendarValue\":\"standard\","
                + "\"timezone\":\"Asia/Ho_Chi_Minh\"}");
        instance.setScopeType(ScopeTypes.CASE);
        instance.setScopeId("scope-" + System.nanoTime());
        instance.setState(InstanceStates.COMPLETED);
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(createdAt);
        instance.setCompletionActual(completionActual);
        return instance;
    }

    // --- Quickwit projection / fallback honesty (mock contract) ----

    @Test
    void quickwitProjectionIsNeverClaimedLiveAndFallbackIsDegraded() {
        var projection = overviewWith(List.of(),
                new AuditSearchService.SearchResult(List.of(),
                        "quickwit", false, true), true)
                .overview("qw-tenant", 4, Instant.now());
        assertEquals("quickwit", projection.auditSource());
        assertEquals("projection", projection.auditFreshness());
        assertTrue(projection.auditProjectionEnabled());
        assertTrue(projection.auditStale());
        assertFalse(projection.auditDegraded());
        assertTrue(projection.auditHasMore());

        var fallback = overviewWith(List.of(),
                new AuditSearchService.SearchResult(List.of(),
                        "postgres", true, false), true)
                .overview("qw-tenant", 4, Instant.now());
        assertEquals("postgres", fallback.auditSource());
        assertEquals("live", fallback.auditFreshness());
        assertTrue(fallback.auditProjectionEnabled());
        assertFalse(fallback.auditStale());
        assertTrue(fallback.auditDegraded());

        var disabled = overviewWith(List.of(),
                new AuditSearchService.SearchResult(List.of(),
                        "postgres", false, false), false)
                .overview("qw-tenant", 4, Instant.now());
        assertFalse(disabled.auditProjectionEnabled());
        assertFalse(disabled.auditDegraded());
        assertFalse(disabled.auditStale());
    }

    private SlaOverviewService overviewWith(
            List<SlaInstanceEntity> instances,
            AuditSearchService.SearchResult auditResult,
            boolean quickwitEnabled) {
        SlaInstanceRepository instanceRepo =
                mock(SlaInstanceRepository.class);
        when(instanceRepo.findByTenantIdOrderByIdDesc(any(), any()))
                .thenReturn(instances);
        SlaAuditRepository auditRepo = mock(SlaAuditRepository.class);
        when(auditRepo.findByTenantIdAndEventTypeInOrderByIdDesc(
                any(), any(), any())).thenReturn(List.of());
        when(auditRepo
                .findByTenantIdAndSlaInstanceIdInAndEventTypeInOrderByIdAsc(
                        any(), any(), any())).thenReturn(List.of());
        AuditSearchService auditSearch = mock(AuditSearchService.class);
        when(auditSearch.search(any(), any())).thenReturn(auditResult);
        HolidayCalendarService holidays =
                mock(HolidayCalendarService.class);
        when(holidays.find(any(), any())).thenReturn(null);
        QuickwitProperties properties = new QuickwitProperties();
        properties.setEnabled(quickwitEnabled);
        return new SlaOverviewService(instanceRepo, auditRepo,
                auditSearch, new BusinessCalendarEngine(), holidays,
                List.of(), properties, null);
    }

    // --- at-risk / breach event dedupe ------------------------------

    @Test
    void riskEventsDedupePerInstanceMilestoneAndWindow() {
        ApplicationEventPublisher publisher =
                mock(ApplicationEventPublisher.class);
        UnifiedAuditService audit = mock(UnifiedAuditService.class);
        SlaRiskEventDetector detector =
                new SlaRiskEventDetector(publisher, audit);
        Instant now = Instant.parse("2026-12-22T10:00:00Z");

        SlaInstanceEntity atRisk = riskInstance(1L,
                now.plus(3, ChronoUnit.HOURS), false);
        SlaInstanceEntity breached = riskInstance(2L,
                now.minus(1, ChronoUnit.HOURS), true);
        SlaInstanceEntity suspended = riskInstance(3L,
                now.plus(30, ChronoUnit.MINUTES), false);
        suspended.setState(InstanceStates.SUSPENDED);
        List<SlaInstanceEntity> instances =
                List.of(atRisk, breached, suspended);

        var first = detector.detect("risk-tenant", instances, 4, now);
        assertEquals(1, first.atRiskDetected());
        assertEquals(1, first.breachesDetected());
        assertEquals(2, first.eventsPublished());
        assertEquals(0, first.eventsDeduped());

        // Repeat overview inside the window: nothing new published.
        var repeat = detector.detect("risk-tenant", instances, 4,
                now.plus(5, ChronoUnit.MINUTES));
        assertEquals(0, repeat.eventsPublished());
        assertEquals(2, repeat.eventsDeduped());

        // Next window: at-risk re-notifies once, breach stays once.
        var nextWindow = detector.detect("risk-tenant", instances, 4,
                now.plus(61, ChronoUnit.MINUTES));
        assertEquals(1, nextWindow.eventsPublished());
        assertEquals(1, nextWindow.eventsDeduped());

        verify(publisher, times(3)).publishEvent(any(Object.class));
        verify(audit, times(3)).record(any());
        // Other tenant is a different dedupe space.
        var otherTenant = detector.detect("other-tenant", instances, 4,
                now);
        assertEquals(2, otherTenant.eventsPublished());
    }

    private SlaInstanceEntity riskInstance(long id, Instant completionDue,
                                           boolean breached) {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId("risk-tenant");
        instance.setDefinitionKey("loanApplicationSLA");
        instance.setDefinitionVersion(1);
        instance.setScopeType(ScopeTypes.CASE);
        instance.setScopeId("case-" + id);
        instance.setState(InstanceStates.ACTIVE);
        instance.setCreatedAt(Instant.parse("2026-12-22T00:00:00Z"));
        instance.setCompletionDue(completionDue);
        instance.setCompletionBreached(breached);
        // id is generated in production; set via reflection for the
        // pure detector test (no persistence involved).
        try {
            var field = SlaInstanceEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(instance, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return instance;
    }

    // --- Work urgency sort + Get Next Work --------------------------

    @Test
    void workInboxSortsByUrgencyAndGetNextWorkClaimsEligibleOnly() {
        String tenant = "residual-" + System.nanoTime();
        Instant now = Instant.now();
        // A: breached (65), officers. E: breached (65) but assigned
        // and lower impact. B: at-risk (~26), officers. C: no SLA,
        // managers only. D: breached but SLA suspended.
        String a = task(tenant, "A breached", 50, "officers", null);
        sla(tenant, a, InstanceStates.ACTIVE, now.minus(2,
                ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS), true);
        String e = task(tenant, "E assigned", 10, "officers", "someone");
        sla(tenant, e, InstanceStates.ACTIVE, now.minus(2,
                ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS), true);
        String b = task(tenant, "B at risk", 90, "officers", null);
        sla(tenant, b, InstanceStates.ACTIVE, null,
                now.plus(30, ChronoUnit.MINUTES), false);
        String c = task(tenant, "C managers", 99, "managers", null);
        String d = task(tenant, "D suspended", 80, "officers", null);
        sla(tenant, d, InstanceStates.SUSPENDED, now.minus(2,
                ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS), true);

        Set<String> groups = Set.of("access-forms", "officers");
        Map<String, Object> inbox = workTasks.tasks(tenant, null,
                "open", "officer1", groups, 0, 0, null, "urgency", null);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items =
                (List<Map<String, Object>>) inbox.get("items");
        assertEquals(List.of(a, e, b, c, d),
                items.stream().map(r -> String.valueOf(r.get("taskId")))
                        .toList());
        @SuppressWarnings("unchecked")
        Map<String, Object> urgencyA =
                (Map<String, Object>) items.get(0).get("urgency");
        assertEquals(65, urgencyA.get("score"));
        assertTrue(String.valueOf(urgencyA.get("rankingReason"))
                .contains("COMPLETION_OVERDUE"));
        // Row urgency under every sort (QA3-4), not only urgency.
        Map<String, Object> defaultInbox = workTasks.tasks(tenant,
                null, "open", "officer1", groups, 0, 0, null, null, null);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> defaultItems =
                (List<Map<String, Object>>) defaultInbox.get("items");
        assertTrue(defaultItems.stream()
                .allMatch(r -> r.get("urgency") instanceof Map));

        // Peek: highest eligible is A; C (skill), D (suspended) and
        // E (assigned) are not eligible.
        Map<String, Object> peek = workTasks.getNextWork(tenant,
                "officer1", groups, null, null, false);
        assertEquals("SELECTED", peek.get("reason"));
        assertEquals(false, peek.get("claimed"));
        assertEquals(2, peek.get("eligible"));
        @SuppressWarnings("unchecked")
        Map<String, Object> peekTask =
                (Map<String, Object>) peek.get("task");
        assertEquals(a, peekTask.get("taskId"));
        assertNull(taskService.createTaskQuery().taskId(a)
                .singleResult().getAssignee());

        // Queue threshold above every eligible urgency.
        Map<String, Object> below = workTasks.getNextWork(tenant,
                "officer1", groups, 70, null, false);
        assertEquals("NO_ELIGIBLE_WORK", below.get("reason"));
        assertNull(below.get("task"));
        assertEquals(2, below.get("belowThreshold"));

        // Queue filter the caller is not a candidate for.
        Map<String, Object> wrongQueue = workTasks.getNextWork(tenant,
                "officer1", groups, null, "managers", false);
        assertEquals("NO_ELIGIBLE_WORK", wrongQueue.get("reason"));

        // Claim path takes A, then B; then nothing eligible remains.
        Map<String, Object> claimed = workTasks.getNextWork(tenant,
                "officer1", groups, null, "officers", true);
        assertEquals(true, claimed.get("claimed"));
        @SuppressWarnings("unchecked")
        Map<String, Object> claimedTask =
                (Map<String, Object>) claimed.get("task");
        assertEquals(a, claimedTask.get("taskId"));
        assertEquals("officer1", claimedTask.get("assignee"));

        Map<String, Object> claimedB = workTasks.getNextWork(tenant,
                "officer1", groups, null, null, true);
        @SuppressWarnings("unchecked")
        Map<String, Object> claimedBTask =
                (Map<String, Object>) claimedB.get("task");
        assertEquals(b, claimedBTask.get("taskId"));

        Map<String, Object> empty = workTasks.getNextWork(tenant,
                "officer1", groups, null, null, true);
        assertEquals("NO_ELIGIBLE_WORK", empty.get("reason"));

        // Fail-closed inputs.
        assertThrows(WorkException.class, () -> workTasks.getNextWork(
                tenant, "officer1", groups, 101, null, false));
        assertThrows(WorkException.class, () -> workTasks.getNextWork(
                tenant, null, groups, null, null, false));
        assertThrows(WorkException.class, () -> workTasks.tasks(tenant,
                null, "open", "officer1", groups, 0, 0, null, "bogus",
                null));
    }

    private String task(String tenant, String name, int priority,
                        String candidateGroup, String assignee) {
        Task task = taskService.newTask();
        task.setName(name);
        task.setTenantId(tenant);
        task.setPriority(priority);
        if (assignee != null) {
            task.setAssignee(assignee);
        }
        taskService.saveTask(task);
        if (candidateGroup != null) {
            taskService.addCandidateGroup(task.getId(), candidateGroup);
        }
        return task.getId();
    }

    private void sla(String tenant, String taskId, String state,
                     Instant reactionDue, Instant completionDue,
                     boolean breached) {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId(tenant);
        instance.setDefinitionKey("loanApplicationSLA");
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot("{}");
        instance.setScopeType(ScopeTypes.TASK);
        instance.setScopeId(taskId);
        instance.setTaskId(taskId);
        instance.setState(state);
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(Instant.now().minus(5, ChronoUnit.HOURS));
        instance.setReactionDue(reactionDue);
        instance.setCompletionDue(completionDue);
        instance.setReactionBreached(breached);
        instance.setCompletionBreached(breached);
        instanceRepository.save(instance);
    }
}
