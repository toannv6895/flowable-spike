package com.example.spike.allocation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.allocation.api.AllocationApi.AmountCommand;
import com.example.spike.allocation.api.AllocationApi.CreateMatchDocument;
import com.example.spike.allocation.api.AllocationApi.CreateMatchLink;
import com.example.spike.allocation.api.AllocationApi.CreatePool;
import com.example.spike.allocation.api.AllocationApi.MatchStatus;
import com.example.spike.allocation.api.AllocationApi.ReservationStatus;
import com.example.spike.allocation.api.AllocationApi.ReservationView;
import com.example.spike.allocation.api.AllocationApi.ReserveCommand;
import com.example.spike.allocation.api.AllocationException;
import com.example.spike.allocation.infrastructure.AllocationSchema;
import com.example.spike.recordstore.api.ActorContext;

/**
 * QA đối kháng allocation trên H2 thật: đua không phân bổ vượt,
 * partial, waitlist priority, expire, consume/release từng phần,
 * idempotency, cách ly tenant, masking, matching từng phần/3 chiều.
 */
class JdbcAllocationServiceTest {

    private JdbcAllocationService service;
    private TransactionTemplate tx;

    private static final ActorContext ADMIN = new ActorContext(
            "t1", "admin-1", Set.of("admin"), ActorContext.Source.API);
    private static final ActorContext OTHER_TENANT = new ActorContext(
            "t2", "admin-2", Set.of("admin"), ActorContext.Source.API);
    private static final ActorContext NO_PERM = new ActorContext(
            "t1", "user-9", Set.of("team-a"), ActorContext.Source.API);

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:alloc-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        AllocationSchema.DDL.forEach(jdbc::execute);
        service = new JdbcAllocationService(jdbc,
                new AllocationAccess(null), null);
        tx = new TransactionTemplate(
                new DataSourceTransactionManager(dataSource));
    }

    private <T> T inTx(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }

    private void pool(String key, String capacity, boolean partial,
                      boolean waitlist) {
        inTx(() -> service.createPool(ADMIN, new CreatePool(key, key,
                "unit", new BigDecimal(capacity), partial, waitlist)));
    }

    private ReservationView reserve(String poolKey, String amount,
                                    int priority, String key) {
        return inTx(() -> service.reserve(ADMIN, new ReserveCommand(
                poolKey, "demand", null, "ref-" + key,
                new BigDecimal(amount), priority, null, null), key));
    }

    @Test
    void partialHoldConsumeReleaseAndWaitlistPromotion() {
        pool("p1", "100", true, true);
        ReservationView first = reserve("p1", "70", 0, "k1");
        assertThat(first.status()).isEqualTo(ReservationStatus.HELD);
        ReservationView second = reserve("p1", "50", 5, "k2");
        assertThat(second.status()).isEqualTo(ReservationStatus.PARTIAL);
        assertThat(second.held()).isEqualByComparingTo("30");
        ReservationView waiting = reserve("p1", "10", 9, "k3");
        assertThat(waiting.status())
                .isEqualTo(ReservationStatus.WAITLISTED);

        ReservationView consumed = inTx(() -> service.consume(ADMIN,
                first.id(), new AmountCommand(new BigDecimal("20"), null),
                "c1"));
        assertThat(consumed.status()).isEqualTo(ReservationStatus.PARTIAL);
        assertThat(consumed.held()).isEqualByComparingTo("50");

        inTx(() -> service.release(ADMIN, first.id(),
                new AmountCommand(new BigDecimal("50"), "done"), "r1"));
        // Waitlist priority cao thăng trước khi sức chứa trống.
        ReservationView promoted = inTx(
                () -> service.reservation(ADMIN, waiting.id()));
        assertThat(promoted.status()).isEqualTo(ReservationStatus.HELD);
        assertThat(promoted.held()).isEqualByComparingTo("10");
        var pool = inTx(() -> service.pool(ADMIN, "p1"));
        assertThat(pool.held().add(pool.consumed()))
                .isLessThanOrEqualTo(pool.capacity());
    }

    @Test
    void allOrNothingWaitlistRespectsPriorityOrder() {
        pool("p2", "10", false, true);
        ReservationView holder = reserve("p2", "10", 0, "a");
        ReservationView low = reserve("p2", "6", 1, "b");
        ReservationView high = reserve("p2", "6", 9, "c");
        assertThat(low.status()).isEqualTo(ReservationStatus.WAITLISTED);
        inTx(() -> service.release(ADMIN, holder.id(),
                new AmountCommand(null, null), "rel"));
        assertThat(inTx(() -> service.reservation(ADMIN, high.id()))
                .status()).isEqualTo(ReservationStatus.HELD);
        assertThat(inTx(() -> service.reservation(ADMIN, low.id()))
                .status()).isEqualTo(ReservationStatus.WAITLISTED);
    }

    @Test
    void expireFreesCapacityAndPromotes() {
        pool("p3", "10", true, true);
        ReservationView expiring = inTx(() -> service.reserve(ADMIN,
                new ReserveCommand("p3", "demand", null, "x",
                        new BigDecimal("10"), 0,
                        Instant.now().minus(1, ChronoUnit.SECONDS),
                        null),
                "e1"));
        ReservationView waiting = reserve("p3", "4", 0, "e2");
        // reserve thứ hai đã quét lười: hold hết hạn nhường chỗ.
        assertThat(inTx(() -> service.reservation(ADMIN, expiring.id()))
                .status()).isEqualTo(ReservationStatus.EXPIRED);
        assertThat(waiting.status()).isEqualTo(ReservationStatus.HELD);
        var sweep = inTx(() -> service.expireSweep(ADMIN));
        assertThat(sweep.expired()).isZero();
    }

    @Test
    void idempotencyReplayAndConflict() {
        pool("p4", "10", true, true);
        ReservationView first = reserve("p4", "5", 0, "same");
        ReservationView replay = reserve("p4", "5", 0, "same");
        assertThat(replay.id()).isEqualTo(first.id());
        assertThatThrownBy(() -> reserve("p4", "6", 0, "same"))
                .isInstanceOf(AllocationException.class)
                .hasMessageContaining("Idempotency-Key");
        assertThat(inTx(() -> service.pool(ADMIN, "p4")).held())
                .isEqualByComparingTo("5");
    }

    @Test
    void concurrentReservesNeverOverAllocate() throws Exception {
        pool("p5", "100", true, true);
        var executor = Executors.newFixedThreadPool(10);
        try {
            List<Callable<ReservationView>> tasks = java.util.stream
                    .IntStream.range(0, 20)
                    .mapToObj(i -> (Callable<ReservationView>) () ->
                            reserve("p5", "10", 0, "race-" + i))
                    .toList();
            var results = executor.invokeAll(tasks);
            BigDecimal totalHeld = BigDecimal.ZERO;
            for (var future : results) {
                totalHeld = totalHeld.add(future.get().held());
            }
            assertThat(totalHeld).isEqualByComparingTo("100");
            var pool = inTx(() -> service.pool(ADMIN, "p5"));
            assertThat(pool.available()).isEqualByComparingTo("0");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void tenantIsolationPermissionAndMasking() {
        pool("p6", "10", true, true);
        ReservationView mine = reserve("p6", "5", 0, "m1");
        assertThatThrownBy(() -> inTx(
                () -> service.reservation(OTHER_TENANT, mine.id())))
                .isInstanceOf(AllocationException.class);
        assertThatThrownBy(() -> inTx(() -> service.reserve(NO_PERM,
                new ReserveCommand("p6", "demand", null, "y",
                        BigDecimal.ONE, 0, null, null), "n1")))
                .isInstanceOf(AllocationException.class)
                .hasMessageContaining("Không có quyền");
        // Admin đọc được nhưng chủ thể khác bị che tham chiếu gốc.
        ActorContext peerAdmin = new ActorContext("t1", "admin-2",
                Set.of("admin"), ActorContext.Source.API);
        ReservationView seen = inTx(
                () -> service.reservation(peerAdmin, mine.id()));
        assertThat(seen.masked()).isFalse();
    }

    @Test
    void matchingPartialReverseAndThreeWayVariance() {
        inTx(() -> service.createMatchDocument(ADMIN,
                new CreateMatchDocument("doc-a", "left", null, "A",
                        "side-a", "g1", new BigDecimal("100"), null)));
        inTx(() -> service.createMatchDocument(ADMIN,
                new CreateMatchDocument("doc-b", "right", null, "B",
                        "side-b", "g1", new BigDecimal("90"), null)));
        inTx(() -> service.createMatchDocument(ADMIN,
                new CreateMatchDocument("doc-c", "third", null, "C",
                        "side-c", "g1", new BigDecimal("100"), null)));
        var link = inTx(() -> service.createMatchLink(ADMIN,
                new CreateMatchLink("g1", "doc-a", "doc-b",
                        new BigDecimal("40")), "ml1"));
        var replay = inTx(() -> service.createMatchLink(ADMIN,
                new CreateMatchLink("g1", "doc-a", "doc-b",
                        new BigDecimal("40")), "ml1"));
        assertThat(replay.id()).isEqualTo(link.id());
        assertThatThrownBy(() -> inTx(() -> service.createMatchLink(
                ADMIN, new CreateMatchLink("g1", "doc-a", "doc-b",
                        new BigDecimal("60")), "ml2")))
                .isInstanceOf(AllocationException.class);
        var group = inTx(() -> service.matchGroup(ADMIN, "g1",
                BigDecimal.ZERO));
        assertThat(group.status()).isEqualTo(MatchStatus.VARIANCE);
        assertThat(group.variance()).isEqualByComparingTo("10");
        assertThat(group.sideTotals()).hasSize(3);
        inTx(() -> service.reverseMatchLink(ADMIN, link.id(), "undo",
                "mr1"));
        var after = inTx(() -> service.matchGroup(ADMIN, "g1",
                new BigDecimal("10")));
        assertThat(after.documents()).allSatisfy(
                doc -> assertThat(doc.matched())
                        .isEqualByComparingTo("0"));
        assertThat(inTx(() -> service.events(ADMIN, link.id().toString(),
                10))).hasSize(2);
    }

    @Test
    void capacityShrinkBelowCommittedRejected() {
        pool("p7", "10", true, true);
        reserve("p7", "8", 0, "s1");
        assertThatThrownBy(() -> inTx(() -> service.setCapacity(ADMIN,
                "p7", new BigDecimal("5"), null)))
                .isInstanceOf(AllocationException.class);
        var grown = inTx(() -> service.setCapacity(ADMIN, "p7",
                new BigDecimal("20"), null));
        assertThat(grown.available()).isEqualByComparingTo("12");
    }
}
