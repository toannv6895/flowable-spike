package com.example.spike.sla;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.multilevel.application.MlClockService;
import com.example.spike.sla.multilevel.application.MlEscalationScheduler;
import com.example.spike.sla.multilevel.persistence.MlClockEntity;
import com.example.spike.sla.multilevel.persistence.MlClockRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * S4 regressions: escalation scheduler starvation, tenant filtering
 * after the batch limit, round-robin fairness under a small scan
 * budget, and the claim lease. Before S4 the scan took the 200
 * lowest-id due clocks every time (a due clock stays due until it
 * closes, so clock 201+ was never evaluated) and filtered tenant
 * in memory after that limit.
 *
 * <p>Instants are in the past relative to the test run so
 * {@code evaluate}'s not-future guard passes.
 */
@SpringBootTest(properties = "sla.multilevel.scheduler-enabled=false")
class SlaEscalationSchedulerFairnessTest {

    private static final Instant START = Instant.parse("2026-12-14T01:00:00Z");
    private static final Instant DEADLINE = Instant.parse("2026-12-14T02:00:00Z");
    private static final Instant SCAN = Instant.parse("2026-12-14T03:00:00Z");

    @Autowired
    private MlClockRepository clocks;
    @Autowired
    private MlClockService clockService;
    @Autowired
    private MlEscalationScheduler scheduler;

    private List<MlClockEntity> insertDueClocks(String tenant, int count) {
        List<MlClockEntity> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            MlClockEntity clock = new MlClockEntity();
            clock.setTenantId(tenant);
            clock.setSubjectId("case-" + i);
            clock.setLevel("CASE");
            clock.setScopeKey("case");
            clock.setRunNumber(1);
            clock.setState(MlConstants.STATE_RUNNING);
            clock.setAnchorType(MlConstants.ANCHOR_SELF);
            clock.setStartAt(START);
            clock.setEnteredAt(START);
            clock.setFirstStartAt(START);
            clock.setDeadlineMinutes(60);
            clock.setDeadlineAt(DEADLINE);
            clock.setCalendarPreset("standard");
            clock.setTimezone("Asia/Ho_Chi_Minh");
            clock.setRecipient("lead@example.com");
            clock.setActiveKey(tenant + "|case-" + i + "|CASE|case");
            rows.add(clock);
        }
        return clocks.saveAll(rows);
    }

    private List<MlClockEntity> reload(String tenant) {
        return clocks.findByTenantIdOrderByIdAsc(tenant);
    }

    /** S4: 250 due clocks, one scan — all evaluated, none starved. */
    @Test
    void scanEvaluatesBeyondFirstBatch() {
        String tenant = "s4-starvation";
        insertDueClocks(tenant, 250);

        int evaluated = scheduler.scanAt(tenant, SCAN);

        assertThat(evaluated).isEqualTo(250);
        assertThat(reload(tenant)).allSatisfy(clock -> {
            assertThat(clock.getLastEscalationScanAt()).isEqualTo(SCAN);
            assertThat(clock.getEscalationClaimedUntil()).isNull();
        });
    }

    /**
     * S4: tenant filter is in the query, before the limit. The
     * target tenant's clocks sit behind 210 due clocks of another
     * tenant; the old in-memory filter returned 0 for it.
     */
    @Test
    void tenantScanSeesClocksBeyondGlobalFirstBatch() {
        insertDueClocks("s4-tenant-a", 210);
        insertDueClocks("s4-tenant-b", 5);

        int evaluated = scheduler.scanAt("s4-tenant-b", SCAN);

        assertThat(evaluated).isEqualTo(5);
        assertThat(reload("s4-tenant-b")).allSatisfy(clock ->
                assertThat(clock.getLastEscalationScanAt()).isEqualTo(SCAN));
        assertThat(reload("s4-tenant-a")).allSatisfy(clock ->
                assertThat(clock.getLastEscalationScanAt()).isNull());
    }

    /**
     * S4: with a budget smaller than the due set, consecutive scans
     * rotate — scan 2 takes clocks scan 1 did not touch, and no
     * clock waits more than ceil(due/budget) scans.
     */
    @Test
    void smallBudgetRotatesRoundRobin() {
        String tenant = "s4-round-robin";
        insertDueClocks(tenant, 7);
        MlEscalationScheduler small = new MlEscalationScheduler(
                clocks, clockService,
                java.time.Clock.systemUTC(), true, 2, 3, 120, 60_000);

        assertThat(small.scanAt(tenant, SCAN)).isEqualTo(3);
        Instant second = SCAN.plusSeconds(60);
        assertThat(small.scanAt(tenant, second)).isEqualTo(3);

        List<MlClockEntity> afterTwo = reload(tenant);
        assertThat(afterTwo.stream()
                .filter(c -> SCAN.equals(c.getLastEscalationScanAt()))).hasSize(3);
        assertThat(afterTwo.stream()
                .filter(c -> second.equals(c.getLastEscalationScanAt()))).hasSize(3);
        assertThat(afterTwo.stream()
                .filter(c -> c.getLastEscalationScanAt() == null)).hasSize(1);

        Instant third = SCAN.plusSeconds(120);
        small.scanAt(tenant, third);
        assertThat(reload(tenant)).allSatisfy(clock ->
                assertThat(clock.getLastEscalationScanAt()).isNotNull());
    }

    /**
     * S4: a live claim lease excludes the clock from other scans
     * (exactly one claimer wins the conditional update); once the
     * lease expires the clock is evaluated again — a dead node
     * cannot wedge it.
     */
    @Test
    void claimLeaseExcludesThenExpires() {
        String tenant = "s4-claim";
        List<MlClockEntity> rows = insertDueClocks(tenant, 2);
        Long claimedId = rows.get(0).getId();

        assertThat(clocks.claimEscalation(claimedId, SCAN,
                SCAN.plusSeconds(600))).isEqualTo(1);
        assertThat(clocks.claimEscalation(claimedId, SCAN,
                SCAN.plusSeconds(600))).isEqualTo(0);

        assertThat(scheduler.scanAt(tenant, SCAN)).isEqualTo(1);
        assertThat(clocks.findById(claimedId).orElseThrow()
                .getLastEscalationScanAt()).isNull();

        Instant afterExpiry = SCAN.plusSeconds(601);
        assertThat(scheduler.scanAt(tenant, afterExpiry)).isEqualTo(2);
        MlClockEntity claimed = clocks.findById(claimedId).orElseThrow();
        assertThat(claimed.getLastEscalationScanAt()).isEqualTo(afterExpiry);
        assertThat(claimed.getEscalationClaimedUntil()).isNull();
    }

    /**
     * S4: a clock whose evaluation throws does not block the clocks
     * behind it, and still gets its scan stamp + claim release, so
     * a repeatedly failing clock rotates to the back of the queue
     * instead of occupying the front of every scan.
     */
    @Test
    void failingClockDoesNotBlockOrStarveOthers() {
        String tenant = "s4-failure";
        List<MlClockEntity> rows = insertDueClocks(tenant, 3);
        MlClockService failing = mock(MlClockService.class);
        doThrow(new RuntimeException("boom")).when(failing).evaluate(
                eq(tenant), eq("system"), eq(rows.get(0).getId()), any());
        MlEscalationScheduler withFailure = new MlEscalationScheduler(
                clocks, failing,
                java.time.Clock.systemUTC(), true, 2, 3, 120, 60_000);

        assertThat(withFailure.scanAt(tenant, SCAN)).isEqualTo(2);
        assertThat(reload(tenant)).allSatisfy(clock -> {
            assertThat(clock.getLastEscalationScanAt()).isEqualTo(SCAN);
            assertThat(clock.getEscalationClaimedUntil()).isNull();
        });
    }
}
