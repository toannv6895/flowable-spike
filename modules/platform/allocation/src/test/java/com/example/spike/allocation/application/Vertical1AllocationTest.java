package com.example.spike.allocation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.spike.allocation.api.AllocationApi.ConsumeWithMovementCommand;
import com.example.spike.allocation.api.AllocationApi.CreateMatchDocument;
import com.example.spike.allocation.api.AllocationApi.CreateMatchLink;
import com.example.spike.allocation.api.AllocationApi.CreatePool;
import com.example.spike.allocation.api.AllocationApi.MatchStatus;
import com.example.spike.allocation.api.AllocationApi.MovementBinding;
import com.example.spike.allocation.api.AllocationApi.PoolCandidate;
import com.example.spike.allocation.api.AllocationApi.ReservationStatus;
import com.example.spike.allocation.api.AllocationApi.ReservationView;
import com.example.spike.allocation.api.AllocationApi.ReserveAcrossCommand;
import com.example.spike.allocation.api.AllocationApi.ReserveAcrossResult;
import com.example.spike.allocation.api.AllocationApi.AmountCommand;
import com.example.spike.allocation.api.AllocationException;
import com.example.spike.allocation.infrastructure.AllocationSchema;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.MovementApi;
import com.example.spike.recordstore.api.RecordStore;

/**
 * Lát dọc 1 (2026-12-25): giữ xuyên pool theo sortAt (template gán
 * FIFO ngày nhập / FEFO ngày hết hạn), partial + thiếu tường minh,
 * đua không vượt, hết hạn/trả từng phần, tiêu thụ gắn biến động
 * nguyên tử, đối chiếu 3 chiều tách lệch lượng/giá + trần tích luỹ.
 */
class Vertical1AllocationTest {

    private JdbcAllocationService service;
    private TransactionTemplate tx;
    private final List<MovementApi.AppendCommand> movements =
            new ArrayList<>();
    private volatile boolean movementFails;

    private static final ActorContext ADMIN = new ActorContext(
            "t1", "admin-1", Set.of("admin"), ActorContext.Source.API);
    private static final Instant T1 =
            Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant T2 =
            Instant.parse("2026-02-01T00:00:00Z");
    private static final Instant T3 =
            Instant.parse("2026-03-01T00:00:00Z");

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:vertical1-" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        AllocationSchema.DDL.forEach(jdbc::execute);
        RecordStore fakeStore = (RecordStore) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> {
                    if ("appendMovements".equals(method.getName())) {
                        if (movementFails) {
                            throw new IllegalStateException(
                                    "guard biến động: tồn âm");
                        }
                        @SuppressWarnings("unchecked")
                        List<MovementApi.AppendCommand> commands =
                                (List<MovementApi.AppendCommand>) args[1];
                        movements.addAll(commands);
                        return List.of();
                    }
                    throw new UnsupportedOperationException(
                            method.getName());
                });
        ObjectProvider<RecordStore> provider =
                new ObjectProvider<>() {
                    @Override
                    public RecordStore getObject() {
                        return fakeStore;
                    }

                    @Override
                    public RecordStore getIfAvailable() {
                        return fakeStore;
                    }
                };
        service = new JdbcAllocationService(jdbc,
                new AllocationAccess(null), null, provider);
        tx = new TransactionTemplate(
                new DataSourceTransactionManager(dataSource));
    }

    private <T> T inTx(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }

    private void lotPool(String key, String capacity, Instant sortAt) {
        inTx(() -> service.createPool(ADMIN, new CreatePool(key, key,
                "kg", new BigDecimal(capacity), true, false, sortAt)));
    }

    private ReserveAcrossResult reserveAcross(List<String> poolKeys,
                                              String amount,
                                              boolean partial,
                                              String key) {
        return inTx(() -> service.reserveAcross(ADMIN,
                new ReserveAcrossCommand(
                        poolKeys.stream()
                                .map(poolKey -> new PoolCandidate(poolKey,
                                        null))
                                .toList(),
                        "erp_sales_order", null, "SO-1",
                        new BigDecimal(amount), 0, null, null, partial),
                key));
    }

    @Test
    void fifoFefoOrderPartialAndShortfall() {
        // Ba lô: sortAt là hạn dùng (FEFO) hoặc ngày nhập (FIFO) do
        // template gán; core chỉ lấy sortAt sớm nhất trước.
        lotPool("lot-late", "30", T3);
        lotPool("lot-early", "30", T1);
        lotPool("lot-mid", "30", T2);
        ReserveAcrossResult result = reserveAcross(
                List.of("lot-late", "lot-mid", "lot-early"), "75", true,
                "across-1");
        assertThat(result.granted()).isEqualByComparingTo("75");
        assertThat(result.shortfall()).isEqualByComparingTo("0");
        assertThat(result.reservations())
                .extracting(ReservationView::poolKey)
                .containsExactly("lot-early", "lot-mid", "lot-late");
        assertThat(result.reservations())
                .extracting(row -> row.held().stripTrailingZeros().toPlainString())
                .containsExactly("30", "30", "15");

        ReserveAcrossResult partial = reserveAcross(
                List.of("lot-early", "lot-mid", "lot-late"), "20", true,
                "across-2");
        assertThat(partial.granted()).isEqualByComparingTo("15");
        assertThat(partial.shortfall()).isEqualByComparingTo("5");

        // All-or-nothing: thiếu là lỗi, không giữ thêm gì.
        assertThatThrownBy(() -> reserveAcross(
                List.of("lot-early", "lot-late"), "1", false, "across-3"))
                .isInstanceOf(AllocationException.class);
        assertThat(inTx(() -> service.pool(ADMIN, "lot-late"))
                .available()).isEqualByComparingTo("0");

        // Idempotency: replay cùng batch, không giữ hai lần.
        ReserveAcrossResult replay = reserveAcross(
                List.of("lot-late", "lot-mid", "lot-early"), "75", true,
                "across-1");
        assertThat(replay.batchId()).isEqualTo(result.batchId());
        assertThat(inTx(() -> service.pool(ADMIN, "lot-early")).held())
                .isEqualByComparingTo("30");
    }

    @Test
    void concurrentReserveAcrossNeverOverAllocates() throws Exception {
        lotPool("pool-x", "10", T1);
        lotPool("pool-y", "10", T2);
        var executor = Executors.newFixedThreadPool(10);
        try {
            List<Callable<BigDecimal>> tasks = java.util.stream
                    .IntStream.range(0, 10)
                    .mapToObj(i -> (Callable<BigDecimal>) () -> {
                        try {
                            // Thứ tự ứng viên ngược nhau giữa các luồng:
                            // khoá chuẩn hoá phải chống deadlock.
                            List<String> order = i % 2 == 0
                                    ? List.of("pool-x", "pool-y")
                                    : List.of("pool-y", "pool-x");
                            return reserveAcross(order, "5", true,
                                    "race-" + i).granted();
                        } catch (AllocationException e) {
                            return BigDecimal.ZERO;
                        }
                    }).toList();
            BigDecimal granted = BigDecimal.ZERO;
            for (var future : executor.invokeAll(tasks)) {
                granted = granted.add(future.get());
            }
            assertThat(granted).isEqualByComparingTo("20");
            assertThat(inTx(() -> service.pool(ADMIN, "pool-x"))
                    .available()).isEqualByComparingTo("0");
            assertThat(inTx(() -> service.pool(ADMIN, "pool-y"))
                    .available()).isEqualByComparingTo("0");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void expireAndPartialReleaseAcrossPools() {
        lotPool("exp-a", "10", T1);
        lotPool("exp-b", "10", T2);
        ReserveAcrossResult expiring = inTx(() -> service.reserveAcross(
                ADMIN, new ReserveAcrossCommand(
                        List.of(new PoolCandidate("exp-a", null),
                                new PoolCandidate("exp-b", null)),
                        "demand", null, "D-EXP", new BigDecimal("15"), 0,
                        Instant.now().minus(1, ChronoUnit.SECONDS), null,
                        true),
                "exp-1"));
        assertThat(expiring.reservations()).hasSize(2);
        var sweep = inTx(() -> service.expireSweep(ADMIN));
        assertThat(sweep.expired()).isEqualTo(2);
        assertThat(inTx(() -> service.pool(ADMIN, "exp-a")).available())
                .isEqualByComparingTo("10");
        assertThat(inTx(() -> service.reservation(ADMIN,
                expiring.reservations().get(0).id())).status())
                .isEqualTo(ReservationStatus.EXPIRED);

        ReserveAcrossResult held = reserveAcross(
                List.of("exp-a", "exp-b"), "15", true, "exp-2");
        ReservationView first = held.reservations().get(0);
        ReservationView released = inTx(() -> service.release(ADMIN,
                first.id(),
                new AmountCommand(new BigDecimal("4"), "trả một phần"),
                "exp-rel"));
        assertThat(released.held()).isEqualByComparingTo("6");
        assertThat(released.released()).isEqualByComparingTo("4");
        assertThat(inTx(() -> service.pool(ADMIN, "exp-a")).available())
                .isEqualByComparingTo("4");
    }

    @Test
    void consumeWithMovementIsAtomicAndIdempotent() {
        lotPool("issue-lot", "10", T1);
        ReserveAcrossResult held = reserveAcross(
                List.of("issue-lot"), "10", true, "issue-1");
        ReservationView reservation = held.reservations().get(0);
        java.util.UUID balanceId = java.util.UUID.randomUUID();
        MovementBinding binding = new MovementBinding(
                "erp_stock_lot", balanceId, "qty", new BigDecimal("-4"),
                null, "erp_goods_issue");
        ReservationView consumed = inTx(
                () -> service.consumeWithMovement(ADMIN, reservation.id(),
                        new ConsumeWithMovementCommand(
                                new BigDecimal("4"), "Xuất kho", binding),
                        "issue-consume"));
        assertThat(consumed.held()).isEqualByComparingTo("6");
        assertThat(consumed.consumed()).isEqualByComparingTo("4");
        assertThat(movements).hasSize(1);
        assertThat(movements.get(0).delta())
                .isEqualByComparingTo("-4");
        assertThat(movements.get(0).targetId()).isEqualTo(balanceId);

        // Replay không ghi biến động lần hai.
        inTx(() -> service.consumeWithMovement(ADMIN, reservation.id(),
                new ConsumeWithMovementCommand(new BigDecimal("4"),
                        "Xuất kho", binding),
                "issue-consume"));
        assertThat(movements).hasSize(1);

        // Delta lệch lượng tiêu thụ: chặn trước khi ghi.
        assertThatThrownBy(() -> inTx(
                () -> service.consumeWithMovement(ADMIN, reservation.id(),
                        new ConsumeWithMovementCommand(
                                new BigDecimal("3"), "lệch",
                                new MovementBinding("erp_stock_lot",
                                        balanceId, "qty",
                                        new BigDecimal("-2"), null, null)),
                        "issue-bad")))
                .isInstanceOf(AllocationException.class);
        assertThat(movements).hasSize(1);

        // Guard biến động hỏng: giao dịch rollback, giữ chỗ nguyên vẹn.
        movementFails = true;
        assertThatThrownBy(() -> inTx(
                () -> service.consumeWithMovement(ADMIN, reservation.id(),
                        new ConsumeWithMovementCommand(
                                new BigDecimal("6"), "Xuất nốt",
                                new MovementBinding("erp_stock_lot",
                                        balanceId, "qty",
                                        new BigDecimal("-6"), null, null)),
                        "issue-fail")))
                .isInstanceOf(IllegalStateException.class);
        ReservationView after = inTx(
                () -> service.reservation(ADMIN, reservation.id()));
        assertThat(after.held()).isEqualByComparingTo("6");
        assertThat(after.consumed()).isEqualByComparingTo("4");
    }

    private void matchDoc(String docKey, String side, String group,
                          String total, String qty, String price) {
        inTx(() -> service.createMatchDocument(ADMIN,
                new CreateMatchDocument(docKey, "erp_line", null, docKey,
                        side, group, new BigDecimal(total), null,
                        new BigDecimal(qty), new BigDecimal(price))));
    }

    private void link(String group, String left, String right,
                      String amount, String key) {
        inTx(() -> service.createMatchLink(ADMIN,
                new CreateMatchLink(group, left, right,
                        new BigDecimal(amount)),
                key));
    }

    @Test
    void threeWayPartialVarianceAndCumulativeCap() {
        // PO 100 @10, nhập từng phần 60, hoá đơn 65 @11: lệch lượng
        // và lệch giá tách bạch, trạng thái VARIANCE chặn thanh toán.
        matchDoc("po-1", "PO", "tw1", "1000", "100", "10");
        matchDoc("grn-1", "GRN", "tw1", "600", "60", "10");
        matchDoc("inv-1", "INV", "tw1", "715", "65", "11");
        link("tw1", "po-1", "grn-1", "600", "tw-l1");
        link("tw1", "grn-1", "inv-1", "600", "tw-l2");
        var group = inTx(() -> service.matchGroup(ADMIN, "tw1",
                BigDecimal.ZERO, BigDecimal.ZERO));
        assertThat(group.status()).isEqualTo(MatchStatus.VARIANCE);
        assertThat(group.quantityVariance()).isEqualByComparingTo("40");
        assertThat(group.priceSpread()).isEqualByComparingTo("1");
        assertThat(group.variance()).isEqualByComparingTo("400");
        assertThat(group.sideQuantities().get("PO"))
                .isEqualByComparingTo("100");
        assertThat(group.sideQuantities().get("GRN"))
                .isEqualByComparingTo("60");

        // Hoá đơn thứ hai không vượt trần tích luỹ đã nhập.
        matchDoc("inv-2", "INV", "tw1", "400", "40", "10");
        assertThatThrownBy(() -> link("tw1", "grn-1", "inv-2", "1",
                "tw-l3")).isInstanceOf(AllocationException.class);

        // Nhập nốt 40: lượng PO=GRN=100, hoá đơn tích luỹ 105 vẫn lệch.
        matchDoc("grn-2", "GRN", "tw1", "400", "40", "10");
        link("tw1", "po-1", "grn-2", "400", "tw-l4");
        link("tw1", "grn-2", "inv-1", "115", "tw-l5");
        link("tw1", "grn-2", "inv-2", "285", "tw-l6");
        var after = inTx(() -> service.matchGroup(ADMIN, "tw1",
                BigDecimal.ZERO, BigDecimal.ZERO));
        assertThat(after.quantityVariance()).isEqualByComparingTo("5");
        assertThat(after.status()).isEqualTo(MatchStatus.VARIANCE);
    }

    @Test
    void threeWayFullyMatchedDoesNotDoubleCountMiddleDocument() {
        matchDoc("po-2", "PO", "tw2", "500", "50", "10");
        matchDoc("grn-3", "GRN", "tw2", "500", "50", "10");
        matchDoc("inv-3", "INV", "tw2", "500", "50", "10");
        link("tw2", "po-2", "grn-3", "500", "tw2-l1");
        link("tw2", "grn-3", "inv-3", "500", "tw2-l2");
        var group = inTx(() -> service.matchGroup(ADMIN, "tw2",
                BigDecimal.ZERO, BigDecimal.ZERO));
        assertThat(group.status()).isEqualTo(MatchStatus.MATCHED);
        assertThat(group.documents()).allSatisfy(doc -> {
            assertThat(doc.matched()).isEqualByComparingTo("500");
            assertThat(doc.remaining()).isEqualByComparingTo("0");
        });
        assertThat(group.quantityVariance()).isEqualByComparingTo("0");
        assertThat(group.priceSpread()).isEqualByComparingTo("0");
    }
}
