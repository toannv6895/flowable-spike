package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.application.SlaPendingSignalService;
import com.example.spike.sla.application.SlaPendingSignalSweeper;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalEntity;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalRepository;
import com.example.spike.sla.multilevel.application.MlEscalationActionListener;
import com.example.spike.work.application.SlaAssignmentActionListener;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Real-PostgreSQL race/crash-window gate for the at-least-once
 * duplicate-effect slice. Skipped unless PG_TEST_URL is set, e.g.
 * PG_TEST_URL=jdbc:postgresql://127.0.0.1:18121/slaalo with
 * PG_TEST_USER / PG_TEST_PASSWORD. Boots the full app on the
 * postgres profile (Flyway V1..V38, ddl validate) with the
 * scheduled sweeper disabled; sweeps are driven manually.
 *
 * <p>Proven here, many rounds each: fast-path claim vs sweeper
 * claim has exactly one winner; concurrent fast path + sweeper
 * NOTIFY enqueues exactly one email; a crash after the effect
 * committed but before mark-done replays into effect-ledger
 * suppression (NOTIFY, REASSIGN, RESOLVE); a failed effect rolls
 * the ledger row back so the retry still executes.
 */
@SpringBootTest(properties = {
        "spring.profiles.active=dev,postgres",
        "sla.pending-signal.enabled=false",
        "flowable.process.async-executor-activate=false",
        "flowable.cmmn.async-executor-activate=false",
        "flowable.eventregistry.async-executor-activate=false"
})
@EnabledIfEnvironmentVariable(named = "PG_TEST_URL", matches = ".+")
class SlaPendingSignalRacePgTest {

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> System.getenv("PG_TEST_URL"));
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("PG_TEST_USER",
                        "postgres"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("PG_TEST_PASSWORD",
                        ""));
        registry.add("spring.datasource.hikari.maximum-pool-size",
                () -> "50");
    }

    @Autowired
    private SlaPendingSignalRepository signals;
    @Autowired
    private SlaPendingSignalService pendingSignals;
    @Autowired
    private SlaPendingSignalSweeper sweeper;
    @Autowired
    private MlEscalationActionListener escalationActions;
    @Autowired
    private SlaAssignmentActionListener assignmentActions;
    @Autowired
    private TaskService taskService;
    @Autowired
    private JdbcTemplate jdbc;

    private String uniq(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString()
                .substring(0, 8);
    }

    /** Insert a due PENDING escalation signal; returns its dedupe key. */
    private String insertEscalation(String tenant, String subject,
                                    String action, String recipient,
                                    String taskId, String window) {
        String dedupeKey = SlaPendingSignalService.escalationDedupeKey(
                tenant, subject, MlConstants.LEVEL_CASE,
                "case:" + subject, MlConstants.MILESTONE_DEADLINE,
                recipient, window);
        SlaPendingSignalEntity signal = new SlaPendingSignalEntity();
        signal.setTenantId(tenant);
        signal.setKind(SlaPendingSignalEntity.KIND_ESCALATION_ACTION);
        signal.setDedupeKey(dedupeKey);
        signal.setClockLevel(MlConstants.LEVEL_CASE);
        signal.setClockSubjectId(subject);
        signal.setClockScopeKey("case:" + subject);
        signal.setClockId(7L);
        signal.setTaskId(taskId);
        signal.setMilestone(MlConstants.MILESTONE_DEADLINE);
        signal.setAction(action);
        signal.setRecipient(recipient);
        signal.setWindowKey(window);
        signal.setOccurredAt(Instant.now());
        signal.setState(SlaPendingSignalEntity.STATE_PENDING);
        signal.setAttempts(0);
        Instant now = Instant.now();
        // Due already: the sweeper may claim immediately, which is
        // exactly the slow-fast-path race under test.
        signal.setNextAttemptAt(now.minusSeconds(5));
        signal.setCreatedAt(now.minusSeconds(3600));
        signal.setUpdatedAt(now.minusSeconds(3600));
        signals.saveAndFlush(signal);
        return dedupeKey;
    }

    private MlEscalationEvents.EscalationActionRequested notifyEvent(
            String tenant, String subject, String dedupeKey) {
        return new MlEscalationEvents.EscalationActionRequested(
                tenant, 7L, subject, MlConstants.LEVEL_CASE,
                "case:" + subject, "task-1",
                MlConstants.MILESTONE_DEADLINE, MlConstants.ACTION_NOTIFY,
                "lead@example.com", Instant.now(), "w-race", dedupeKey);
    }

    private long emailCount(String subject) {
        Long count = jdbc.queryForObject(
                "select count(*) from notification_email_queue "
                        + "where subject like ?",
                Long.class, "%" + subject + "%");
        return count == null ? 0 : count;
    }

    private long auditCount(String detailLike) {
        Long count = jdbc.queryForObject(
                "select count(*) from unified_audit where detail like ?",
                Long.class, detailLike);
        return count == null ? 0 : count;
    }

    private String pendingState(String dedupeKey) {
        return jdbc.queryForObject(
                "select state from sla_pending_signal where dedupe_key = ?",
                String.class, dedupeKey);
    }

    /** Run tasks released simultaneously; collect failures. */
    private List<Throwable> race(List<Callable<?>> tasks) throws Exception {
        var pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (Callable<?> task : tasks) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await(10, TimeUnit.SECONDS);
                return task.call();
            }));
        }
        ready.await(10, TimeUnit.SECONDS);
        go.countDown();
        List<Throwable> failures = new ArrayList<>();
        for (Future<?> future : futures) {
            try {
                future.get(60, TimeUnit.SECONDS);
            } catch (Exception e) {
                failures.add(e.getCause() == null ? e : e.getCause());
            }
        }
        pool.shutdownNow();
        return failures;
    }

    @Test
    void claimRaceFastPathVsSweeperExactlyOneWinnerManyRounds()
            throws Exception {
        for (int round = 0; round < 50; round++) {
            String tenant = uniq("tenant-claim");
            String subject = uniq("case-claim");
            String dedupeKey = insertEscalation(tenant, subject,
                    MlConstants.ACTION_NOTIFY, "lead@example.com",
                    "task-1", "w" + round);
            Long id = jdbc.queryForObject(
                    "select id from sla_pending_signal "
                            + "where dedupe_key = ?",
                    Long.class, dedupeKey);
            AtomicInteger winners = new AtomicInteger();
            List<Callable<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                tasks.add(() -> {
                    if (pendingSignals.claimFastPath(dedupeKey)
                            .status()
                            == SlaPendingSignalService.ClaimStatus
                                    .CLAIMED) {
                        winners.incrementAndGet();
                    }
                    return null;
                });
                tasks.add(() -> {
                    Instant now = Instant.now();
                    if (signals.claim(id,
                            SlaPendingSignalEntity.STATE_PENDING, now,
                            now.plusSeconds(120)) == 1) {
                        winners.incrementAndGet();
                    }
                    return null;
                });
            }
            List<Throwable> failures = race(tasks);
            assertThat(failures).as("round %s failures", round).isEmpty();
            assertThat(winners.get()).as("round %s winners", round)
                    .isEqualTo(1);
        }
    }

    @Test
    void concurrentFastPathAndSweeperNotifyEnqueuesExactlyOnce()
            throws Exception {
        for (int round = 0; round < 30; round++) {
            String tenant = uniq("tenant-notify");
            String subject = uniq("case-notify");
            String dedupeKey = insertEscalation(tenant, subject,
                    MlConstants.ACTION_NOTIFY, "lead@example.com",
                    "task-1", "w" + round);
            var event = notifyEvent(tenant, subject, dedupeKey);
            List<Callable<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                tasks.add(() -> {
                    escalationActions.onEscalationAction(event);
                    return null;
                });
                tasks.add(() -> sweeper.sweepAt(Instant.now()));
            }
            List<Throwable> failures = race(tasks);
            assertThat(failures).as("round %s failures", round).isEmpty();
            assertThat(emailCount(subject))
                    .as("round %s emails", round).isEqualTo(1);
            assertThat(pendingState(dedupeKey))
                    .as("round %s state", round)
                    .isEqualTo(SlaPendingSignalEntity.STATE_DONE);
        }
    }

    @Test
    void crashAfterNotifyEffectBeforeMarkDoneReplaysSuppressed() {
        String tenant = uniq("tenant-crash");
        String subject = uniq("case-crash");
        String dedupeKey = insertEscalation(tenant, subject,
                MlConstants.ACTION_NOTIFY, "lead@example.com", "task-1",
                "w-crash");
        var event = notifyEvent(tenant, subject, dedupeKey);

        // Fast path claims and the effect commits; then the JVM
        // "crashes" before mark-done.
        var claim = pendingSignals.claimFastPath(dedupeKey);
        assertThat(claim.mayExecute()).isTrue();
        escalationActions.execute(event);
        assertThat(emailCount(subject)).isEqualTo(1);

        // Lease expires; sweeper replays the still-PENDING signal.
        jdbc.update("update sla_pending_signal set claimed_until = ?, "
                        + "next_attempt_at = ? where dedupe_key = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(10)),
                java.sql.Timestamp.from(Instant.now().minusSeconds(10)),
                dedupeKey);
        sweeper.sweepAt(Instant.now());

        assertThat(emailCount(subject)).isEqualTo(1);
        assertThat(pendingState(dedupeKey))
                .isEqualTo(SlaPendingSignalEntity.STATE_DONE);
        assertThat(auditCount("%" + subject
                + "%duplicateSuppressed%")).isGreaterThanOrEqualTo(1);
    }

    private Task standaloneTask(String tenant, String assignee) {
        Task task = taskService.newTask();
        task.setName(uniq("sla-race-task"));
        task.setTenantId(tenant);
        taskService.saveTask(task);
        taskService.setAssignee(task.getId(), assignee);
        return taskService.createTaskQuery().taskId(task.getId())
                .singleResult();
    }

    private MlEscalationEvents.AssignmentActionRequested assignment(
            String tenant, String subject, String taskId, String action,
            String recipient, String dedupeKey) {
        return new MlEscalationEvents.AssignmentActionRequested(
                tenant, 7L, subject, MlConstants.LEVEL_STEP,
                "step:" + taskId, taskId,
                MlConstants.MILESTONE_DEADLINE, action, recipient,
                Instant.now(), dedupeKey);
    }

    @Test
    void concurrentReassignAppliesOnceAndAuditsSuppression()
            throws Exception {
        for (int round = 0; round < 10; round++) {
            String tenant = uniq("tenant-reassign");
            String subject = uniq("case-reassign");
            Task task = standaloneTask(tenant, "alice");
            String dedupeKey = insertEscalation(tenant, subject,
                    MlConstants.ACTION_REASSIGN, "lead-1", task.getId(),
                    "w" + round);
            var event = assignment(tenant, subject, task.getId(),
                    MlConstants.ACTION_REASSIGN, "lead-1", dedupeKey);
            List<Callable<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                tasks.add(() -> {
                    assignmentActions.onAssignmentAction(event);
                    return null;
                });
            }
            List<Throwable> failures = race(tasks);
            assertThat(failures).as("round %s failures", round).isEmpty();
            Task after = taskService.createTaskQuery()
                    .taskId(task.getId()).singleResult();
            assertThat(after.getAssignee()).isEqualTo("lead-1");
            assertThat(auditCount("%reassigned task=" + task.getId()
                    + "%")).as("round %s reassigned audits", round)
                    .isEqualTo(1);
        }
    }

    @Test
    void concurrentResolveCompletesOnceAndReplayIsSuppressed()
            throws Exception {
        for (int round = 0; round < 10; round++) {
            String tenant = uniq("tenant-resolve");
            String subject = uniq("case-resolve");
            Task task = standaloneTask(tenant, "alice");
            String dedupeKey = insertEscalation(tenant, subject,
                    MlConstants.ACTION_RESOLVE, "lead-1", task.getId(),
                    "w" + round);
            var event = assignment(tenant, subject, task.getId(),
                    MlConstants.ACTION_RESOLVE, "lead-1", dedupeKey);
            List<Callable<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                tasks.add(() -> {
                    assignmentActions.onAssignmentAction(event);
                    return null;
                });
            }
            List<Throwable> failures = race(tasks);
            assertThat(failures).as("round %s failures", round).isEmpty();
            assertThat(taskService.createTaskQuery()
                    .taskId(task.getId()).singleResult()).isNull();
            assertThat(auditCount("%resolved task=" + task.getId()
                    + "%")).as("round %s resolved audits", round)
                    .isEqualTo(1);
            // Crash-window replay after completion: suppressed.
            assignmentActions.onAssignmentAction(event);
            assertThat(auditCount("%resolved task=" + task.getId()
                    + "%")).isEqualTo(1);
        }
    }

    @Test
    void failedEffectRollsLedgerBackSoRetryExecutes() {
        String tenant = uniq("tenant-rollback");
        String subject = uniq("case-rollback");
        Task task = standaloneTask(tenant, "alice");
        String dedupeKey = insertEscalation(tenant, subject,
                MlConstants.ACTION_REASSIGN, "lead-1", task.getId(),
                "w-rollback");

        // Invalid recipient: effect fails inside the ledger
        // transaction, so no ledger row may survive.
        assertThatThrownBy(() -> assignmentActions.onAssignmentAction(
                assignment(tenant, subject, task.getId(),
                        MlConstants.ACTION_REASSIGN,
                        "not-a-user@example.com", dedupeKey)))
                .isInstanceOf(IllegalArgumentException.class);
        Long ledgerRows = jdbc.queryForObject(
                "select count(*) from sla_signal_effect "
                        + "where dedupe_key = ?",
                Long.class, dedupeKey);
        assertThat(ledgerRows).isEqualTo(0);

        // Same dedupe key, valid recipient: executes, not suppressed.
        assignmentActions.onAssignmentAction(assignment(tenant, subject,
                task.getId(), MlConstants.ACTION_REASSIGN, "lead-1",
                dedupeKey));
        Task after = taskService.createTaskQuery().taskId(task.getId())
                .singleResult();
        assertThat(after.getAssignee()).isEqualTo("lead-1");
    }
}
