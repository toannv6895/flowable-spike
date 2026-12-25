package com.example.spike.schedule.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.schedule.api.ScheduleActionHandler;
import com.example.spike.schedule.api.ScheduleException;
import com.example.spike.schedule.infrastructure.JdbcScheduleStore;
import com.example.spike.schedule.infrastructure.ScheduleSchemaInitializer;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * QA đối kháng luồng thật trên H2: materialize idempotent, claim
 * race hai dispatcher, retry->DLQ->requeue, tenant isolation,
 * cancel/reschedule.
 */
class ScheduleFlowTest {

    private JdbcTemplate jdbc;
    private JdbcScheduleStore store;
    private ScheduleService service;

    @BeforeEach
    void setUp() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:sched" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        new ScheduleSchemaInitializer(jdbc).init();
        store = new JdbcScheduleStore(jdbc);
        service = new ScheduleService(store);
    }

    private Map<String, Object> dailyBody(String key, String action) {
        String dtstart = LocalDateTime.now(ZoneId.of("UTC"))
                .minusHours(1).withMinute(0).withSecond(0).withNano(0)
                .toString();
        return new java.util.HashMap<>(Map.of(
                "key", key, "name", key, "rrule", "FREQ=DAILY;COUNT=5",
                "dtstartLocal", dtstart, "zoneId", "UTC",
                "actionKey", action, "maxAttempts", 2,
                "misfirePolicy", "FIRE_ALL_CAPPED"));
    }

    @Test
    void materializeIdempotentAndDispatchOnce() {
        service.saveSchedule("t1", "admin", dailyBody("daily", "log"),
                true);
        int before = service.occurrences("t1", "daily").size();
        assertTrue(before >= 1);
        var again = service.materialize("t1", "admin", "daily",
                Instant.now());
        assertEquals(0, again.get("created"));
        AtomicInteger effects = new AtomicInteger();
        ScheduleActionHandler counting =
                new ScheduleActionHandler() {
                    public String key() {
                        return "log";
                    }
                    public void execute(Context ctx) {
                        if (new JdbcEffectLedger(store).recordOnce(
                                ctx.tenantId(), ctx.idempotencyKey(),
                                "log", "x")) {
                            effects.incrementAndGet();
                        }
                    }
                };
        var dispatcher = new ScheduleDispatcher(store,
                List.of(counting), false, 50, 120);
        dispatcher.dispatchDue(Instant.now());
        dispatcher.dispatchDue(Instant.now());
        assertEquals(1, effects.get());
        assertTrue(service.occurrences("t1", "daily").stream()
                .anyMatch(o -> "DONE".equals(o.get("status"))));
    }

    @Test
    void claimRaceOnlyOneWorkerWins() throws Exception {
        service.saveSchedule("t1", "admin", dailyBody("race", "log"),
                true);
        var due = service.occurrences("t1", "race").stream()
                .filter(o -> "PENDING".equals(o.get("status")))
                .min(java.util.Comparator.comparing(
                        o -> String.valueOf(o.get("scheduledFor"))))
                .orElseThrow();
        long id = ((Number) due.get("id")).longValue();
        Instant now = Instant.parse(
                String.valueOf(due.get("scheduledFor")))
                .plusSeconds(60);
        AtomicInteger wins = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                String worker = "w" + i;
                pool.submit(() -> {
                    start.await();
                    if (store.claim(id, worker, now,
                            now.plusSeconds(120))) {
                        wins.incrementAndGet();
                    }
                    return null;
                });
            }
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(10,
                    java.util.concurrent.TimeUnit.SECONDS));
        }
        assertEquals(1, wins.get());
        // Lease còn hạn: worker khác không claim được; hết hạn: được.
        assertTrue(!store.claim(id, "late", now.plusSeconds(60),
                now.plusSeconds(180)));
        assertTrue(store.claim(id, "late", now.plusSeconds(121),
                now.plusSeconds(240)));
    }

    @Test
    void failingHandlerRetriesThenDeadThenRequeue() {
        service.saveSchedule("t1", "admin", dailyBody("boom", "fail"),
                true);
        ScheduleActionHandler failing = new ScheduleActionHandler() {
            public String key() {
                return "fail";
            }
            public void execute(Context ctx) {
                throw new IllegalStateException("boom");
            }
        };
        var dispatcher = new ScheduleDispatcher(store,
                List.of(failing), false, 50, 120);
        dispatcher.dispatchDue(Instant.now());
        var afterFirst = service.occurrences("t1", "boom").stream()
                .filter(o -> "RETRY".equals(o.get("status")))
                .findFirst().orElseThrow();
        assertEquals(1, ((Number) afterFirst.get("attempts"))
                .intValue());
        // Ép tới hạn lần 2 -> DEAD (maxAttempts=2).
        jdbc.update("update sched_occurrence set next_attempt_at=? "
                + "where status='RETRY'",
                java.sql.Timestamp.from(Instant.now()
                        .minusSeconds(1)));
        dispatcher.dispatchDue(Instant.now());
        assertEquals(1, service.deadLetters("t1").size());
        long deadId = ((Number) service.deadLetters("t1").get(0)
                .get("id")).longValue();
        var requeued = service.requeueOccurrence("t1", "admin", deadId);
        assertEquals("PENDING", requeued.get("status"));
        assertEquals(0, service.deadLetters("t1").size());
    }

    @Test
    void tenantIsolationAndCancelReschedule() {
        service.saveSchedule("t1", "admin", dailyBody("iso", "log"),
                true);
        assertThrows(ScheduleException.class,
                () -> service.getSchedule("t2", "iso"));
        assertTrue(service.listSchedules("t2").isEmpty());
        long id = ((Number) service.occurrences("t1", "iso").get(0)
                .get("id")).longValue();
        assertThrows(ScheduleException.class,
                () -> service.cancelOccurrence("t2", "mallory", id));
        var cancelled = service.cancelOccurrence("t1", "admin", id);
        assertEquals("CANCELLED", cancelled.get("status"));
        var moved = service.rescheduleOccurrence("t1", "admin", id,
                Map.of("scheduledFor", "2030-01-01T00:00:00Z"));
        assertEquals("PENDING", moved.get("status"));
        assertEquals("2030-01-01T00:00:00Z", moved.get("scheduledFor"));
        assertTrue(!service.auditTrail("t1").isEmpty());
    }

    @Test
    void calendarBindPreviewSkipsWeekend() {
        service.saveCalendar("t1", "admin", new java.util.HashMap<>(
                Map.of("key", "office", "name", "Văn phòng",
                        "zoneId", "Asia/Ho_Chi_Minh",
                        "weekly", Map.of(
                                "MONDAY", List.of(List.of("08:00",
                                        "17:00")),
                                "TUESDAY", List.of(List.of("08:00",
                                        "17:00")),
                                "WEDNESDAY", List.of(List.of("08:00",
                                        "17:00")),
                                "THURSDAY", List.of(List.of("08:00",
                                        "17:00")),
                                "FRIDAY", List.of(List.of("08:00",
                                        "17:00"))),
                        "holidays", List.of())), true);
        var preview = service.preview("t1", Map.of(
                "rrule", "FREQ=DAILY", "dtstartLocal",
                LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                        .plusDays(1).withHour(9).withMinute(0)
                        .withSecond(0).withNano(0).toString(),
                "zoneId", "Asia/Ho_Chi_Minh", "calendarKey", "office",
                "count", 5));
        assertEquals(5, preview.size());
        assertTrue(preview.stream().allMatch(p -> {
            var day = LocalDateTime.parse(
                    String.valueOf(p.get("localWall")))
                    .getDayOfWeek();
            return day != java.time.DayOfWeek.SATURDAY
                    && day != java.time.DayOfWeek.SUNDAY;
        }));
    }
}
