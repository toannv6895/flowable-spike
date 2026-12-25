package com.example.spike.datagraph.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.datagraph.api.DataGraphException;
import com.example.spike.datagraph.api.DataGraphModels.CreateGraph;
import com.example.spike.datagraph.api.DataGraphModels.CreateSnapshot;
import com.example.spike.datagraph.api.DataGraphModels.CreateVersion;
import com.example.spike.datagraph.api.DataGraphModels.GraphEdge;
import com.example.spike.datagraph.api.DataGraphModels.GraphVersion;
import com.example.spike.datagraph.api.DataGraphModels.Sensitivity;
import com.example.spike.datagraph.api.DataGraphModels.UpsertNode;
import com.example.spike.datagraph.infrastructure.InMemoryDataGraphRepository;

/**
 * Lát dọc BOM versioned trên kernel datagraph generic (core
 * business-blind: BOM/lệnh sản xuất chỉ là dữ liệu + consumerRef ở
 * lớp ứng dụng). Phủ: cạnh có kiểu, effective-date, chống chu
 * trình, where-used, explosion 3 tầng với phế phẩm (lossPercent)
 * và quy đổi UOM (unit/unitFactor), snapshot lệnh sản xuất bất
 * biến khi đổi version.
 */
class DataGraphBomSliceTest {

    private static final String TENANT = "t1";
    private static final String GRAPH = "bom";
    private DataGraphServiceImpl service;

    @BeforeEach
    void setUp() {
        AuditTrail noop = (AuditTrail) java.lang.reflect.Proxy
                .newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[] { AuditTrail.class },
                        (proxy, method, args) -> null);
        service = new DataGraphServiceImpl(
                new InMemoryDataGraphRepository(), noop);
        service.createGraph(TENANT, "planner",
                new CreateGraph(GRAPH, "Định mức sản xuất",
                        "bom-component", "item", true));
        node("tp", "Thành phẩm A", "finished", "cai");
        node("btp", "Bán thành phẩm B", "semi", "kg");
        node("nl1", "Nguyên liệu 1", "raw", "kg");
        node("nl2", "Nguyên liệu 2", "raw", "lit");
        node("bao", "Bao bì", "packaging", "cai");
    }

    private void node(String key, String label, String type,
                      String unit) {
        service.upsertNode(TENANT, "planner", GRAPH,
                new UpsertNode(key, label, type, Sensitivity.NORMAL,
                        Map.of("unit", unit)), true);
    }

    private static GraphEdge edge(String parent, String child,
                                  String qty, String edgeType,
                                  String unit, String unitFactor,
                                  String lossPercent) {
        return new GraphEdge(parent, child, new BigDecimal(qty),
                BigDecimal.ONE, 0, edgeType, unit,
                unitFactor == null ? null
                        : new BigDecimal(unitFactor),
                lossPercent == null ? null
                        : new BigDecimal(lossPercent));
    }

    private GraphVersion publish(String parent, LocalDate from,
                                 LocalDate to, GraphEdge... edges) {
        GraphVersion v = service.createVersion(TENANT, "planner",
                GRAPH, new CreateVersion(parent, from, to,
                        List.of(edges)));
        return service.publishVersion(TENANT, "planner", GRAPH,
                v.id());
    }

    /** BOM v1: tp -> btp -> nl (3 tầng), hiệu lực nửa đầu 2026. */
    private void seedBomV1() {
        publish("btp", LocalDate.of(2026, 1, 1), null,
                // 800 g/kg, phế phẩm 5% -> 0,84 kg cho 1 kg btp
                edge("btp", "nl1", "800", "component", "g", "0.001",
                        "5"),
                // 0,5 lít/kg, phế phẩm 10% -> 0,55 lít
                edge("btp", "nl2", "0.5", "component", "lit", "1",
                        "10"));
        publish("tp", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 6, 30),
                // 2 kg/cái, phế phẩm 2% -> 2,04 kg
                edge("tp", "btp", "2", "component", "kg", "1", "2"),
                edge("tp", "bao", "1", "packaging", "cai", "1", "0"),
                // nl1 dùng trực tiếp 50 g/cái (diamond)
                edge("tp", "nl1", "50", "component", "g", "0.001",
                        "0"));
    }

    private static void assertQty(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual),
                () -> "expected " + expected + " got " + actual);
    }

    @Test
    void explosionThreeLevelsWithScrapAndUom() {
        seedBomV1();
        var result = service.explode(TENANT, GRAPH, "tp",
                LocalDate.of(2026, 3, 1), new BigDecimal("100"),
                null, null, true);
        // btp = 100 x 2,04 = 204 kg
        assertQty("204", result.totals().get("btp|kg"));
        // nl1 = 204 x 0,84 + 100 x 0,05 = 171,36 + 5 = 176,36 kg
        assertQty("176.36", result.totals().get("nl1|kg"));
        // nl2 = 204 x 0,55 = 112,2 lít (không cộng lẫn kg)
        assertQty("112.2", result.totals().get("nl2|lit"));
        assertQty("100", result.totals().get("bao|cai"));
        // 3 tầng: tp(0) -> btp(1) -> nl1/nl2(2)
        assertTrue(result.lines().stream()
                .anyMatch(l -> l.level() == 2
                        && l.nodeKey().equals("nl1")
                        && "component".equals(l.edgeType())
                        && "kg".equals(l.unit())
                        && l.lossPercent() != null
                        && l.lossPercent()
                                .compareTo(new BigDecimal("5")) == 0));
        assertTrue(result.lines().stream()
                .anyMatch(l -> "packaging".equals(l.edgeType())));
    }

    @Test
    void whereUsedShowsAncestorsWithScrapAndUom() {
        seedBomV1();
        var used = service.whereUsed(TENANT, GRAPH, "nl1",
                LocalDate.of(2026, 3, 1), null, null, true);
        // btp cần 0,84 kg nl1 cho 1 kg; tp qua btp: 2,04 x 0,84;
        // tp trực tiếp: 0,05 kg.
        assertTrue(used.lines().stream().anyMatch(
                l -> l.ancestorNodeKey().equals("btp")
                        && l.cumulativeQuantity().compareTo(
                                new BigDecimal("0.84")) == 0));
        assertTrue(used.lines().stream().anyMatch(
                l -> l.ancestorNodeKey().equals("tp")
                        && l.path().size() == 3
                        && l.cumulativeQuantity().compareTo(
                                new BigDecimal("1.7136")) == 0));
        assertTrue(used.lines().stream().anyMatch(
                l -> l.ancestorNodeKey().equals("tp")
                        && l.path().size() == 2
                        && l.cumulativeQuantity().compareTo(
                                new BigDecimal("0.05")) == 0));
    }

    @Test
    void snapshotOfProductionOrderSurvivesNewVersion() {
        seedBomV1();
        var order = service.createSnapshot(TENANT, "planner", GRAPH,
                new CreateSnapshot("tp", LocalDate.of(2026, 3, 1),
                        new BigDecimal("100"), "LSX-001"), true);
        assertQty("176.36",
                order.explosion().totals().get("nl1|kg"));

        // Version mới hiệu lực từ 2026-07-01: btp 2 -> 3 kg/cái.
        publish("tp", LocalDate.of(2026, 7, 1), null,
                edge("tp", "btp", "3", "component", "kg", "1", "2"),
                edge("tp", "bao", "1", "packaging", "cai", "1", "0"));

        var after = service.explode(TENANT, GRAPH, "tp",
                LocalDate.of(2026, 8, 1), new BigDecimal("100"),
                null, null, true);
        assertQty("306", after.totals().get("btp|kg"));

        // Lệnh cũ không đổi: tra theo mã lệnh, số và hash giữ nguyên.
        var orders = service.listSnapshots(TENANT, GRAPH, "LSX-001");
        assertEquals(1, orders.size());
        assertEquals(order.id(), orders.get(0).id());
        assertEquals(order.contentHash(),
                orders.get(0).contentHash());
        assertQty("204",
                orders.get(0).explosion().totals().get("btp|kg"));
        assertQty("176.36",
                orders.get(0).explosion().totals().get("nl1|kg"));
        // Explosion tại ngày của lệnh cũ vẫn ra version cũ.
        var asOfOrder = service.explode(TENANT, GRAPH, "tp",
                LocalDate.of(2026, 3, 1), new BigDecimal("100"),
                null, null, true);
        assertQty("204", asOfOrder.totals().get("btp|kg"));
    }

    @Test
    void cycleAndOverlapRejected() {
        seedBomV1();
        DataGraphException cycle = assertThrows(
                DataGraphException.class,
                () -> service.createVersion(TENANT, "planner", GRAPH,
                        new CreateVersion("nl1",
                                LocalDate.of(2026, 1, 1), null,
                                List.of(edge("nl1", "tp", "1",
                                        "component", "cai", "1",
                                        "0")))));
        assertEquals(422, cycle.status());

        GraphVersion overlapping = service.createVersion(TENANT,
                "planner", GRAPH,
                new CreateVersion("tp", LocalDate.of(2026, 6, 1),
                        null,
                        List.of(edge("tp", "bao", "2", "packaging",
                                "cai", "1", "0"))));
        DataGraphException overlap = assertThrows(
                DataGraphException.class,
                () -> service.publishVersion(TENANT, "planner",
                        GRAPH, overlapping.id()));
        assertEquals(409, overlap.status());
    }

    @Test
    void typedEdgesAllowSameChildDifferentTypeOnly() {
        // Cùng node con, khác kiểu cạnh: hợp lệ.
        service.createVersion(TENANT, "planner", GRAPH,
                new CreateVersion("tp", LocalDate.of(2027, 1, 1),
                        null,
                        List.of(edge("tp", "bao", "1", "packaging",
                                        "cai", "1", "0"),
                                edge("tp", "bao", "0.1", "byproduct",
                                        "cai", "1", "0"))));
        // Trùng cả con lẫn kiểu: từ chối.
        assertThrows(DataGraphException.class,
                () -> service.createVersion(TENANT, "planner", GRAPH,
                        new CreateVersion("tp",
                                LocalDate.of(2027, 1, 1), null,
                                List.of(edge("tp", "bao", "1",
                                                "packaging", "cai",
                                                "1", "0"),
                                        edge("tp", "bao", "2",
                                                "packaging", "cai",
                                                "1", "0")))));
    }

    @Test
    void uomAndLossValidationFailClosed() {
        // unitFactor khác 1 mà không khai unit: không quy đổi ngầm.
        assertThrows(DataGraphException.class,
                () -> service.createVersion(TENANT, "planner", GRAPH,
                        new CreateVersion("btp",
                                LocalDate.of(2027, 1, 1), null,
                                List.of(edge("btp", "nl1", "800",
                                        "component", null, "0.001",
                                        "0")))));
        // Phế phẩm âm: từ chối.
        assertThrows(DataGraphException.class,
                () -> service.createVersion(TENANT, "planner", GRAPH,
                        new CreateVersion("btp",
                                LocalDate.of(2027, 1, 1), null,
                                List.of(edge("btp", "nl1", "1",
                                        "component", "kg", "1",
                                        "-1")))));
        // edgeType chứa ký tự lạ: từ chối.
        assertThrows(DataGraphException.class,
                () -> service.createVersion(TENANT, "planner", GRAPH,
                        new CreateVersion("btp",
                                LocalDate.of(2027, 1, 1), null,
                                List.of(edge("btp", "nl1", "1",
                                        "bad type!", "kg", "1",
                                        "0")))));
    }

    @Test
    void snapshotListIsTenantScoped() {
        seedBomV1();
        service.createSnapshot(TENANT, "planner", GRAPH,
                new CreateSnapshot("tp", LocalDate.of(2026, 3, 1),
                        BigDecimal.TEN, "LSX-002"), true);
        DataGraphException ex = assertThrows(DataGraphException.class,
                () -> service.listSnapshots("tenant-khac", GRAPH,
                        "LSX-002"));
        assertEquals(404, ex.status());
    }
}
