package com.example.spike.datagraph.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import com.example.spike.datagraph.api.ErrorCodes;
import com.example.spike.datagraph.infrastructure.InMemoryDataGraphRepository;

/**
 * QA đối kháng datagraph: cycle, effective-date, overlap, tenant
 * isolation, deep graph cap, quantity/factor tích lũy, masking,
 * snapshot pin, impact.
 */
class DataGraphServiceImplTest {

    private DataGraphServiceImpl service;

    @BeforeEach
    void setUp() {
        AuditTrail noop = (AuditTrail) java.lang.reflect.Proxy
                .newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[] { AuditTrail.class },
                        (proxy, method, args) -> null);
        service = new DataGraphServiceImpl(
                new InMemoryDataGraphRepository(), noop);
        service.createGraph("t1", "alice",
                new CreateGraph("structure", "Cấu trúc", "contains",
                        "item", true));
        for (String key : List.of("root", "a", "b", "leaf",
                "secret")) {
            service.upsertNode("t1", "alice", "structure",
                    new UpsertNode(key, "Node " + key, "item",
                            key.equals("secret")
                                    ? Sensitivity.RESTRICTED
                                    : Sensitivity.NORMAL,
                            Map.of("code", key)), true);
        }
    }

    private GraphEdge edge(String parent, String child, String qty) {
        return new GraphEdge(parent, child, new BigDecimal(qty),
                BigDecimal.ONE, 0);
    }

    private GraphVersion publish(String parent, LocalDate from,
                                 LocalDate to, GraphEdge... edges) {
        GraphVersion v = service.createVersion("t1", "alice",
                "structure", new CreateVersion(parent, from, to,
                        List.of(edges)));
        return service.publishVersion("t1", "alice", "structure",
                v.id());
    }

    private void seedTree() {
        publish("a", LocalDate.of(2026, 1, 1), null,
                edge("a", "leaf", "3"), edge("a", "secret", "1"));
        publish("b", LocalDate.of(2026, 1, 1), null,
                edge("b", "leaf", "5"));
        publish("root", LocalDate.of(2026, 1, 1), null,
                new GraphEdge("root", "a", new BigDecimal("2"),
                        new BigDecimal("1.5"), 0),
                edge("root", "b", "4"));
    }

    @Test
    void explosionMultipliesQuantityAndFactorAcrossLevels() {
        seedTree();
        var result = service.explode("t1", "structure", "root",
                LocalDate.of(2026, 6, 1), new BigDecimal("10"),
                null, null, true);
        // root 10; a = 10*2*1.5=30; leaf qua a = 30*3=90;
        // b = 40; leaf qua b = 200; totals leaf = 290.
        assertEquals(0, new BigDecimal("290")
                .compareTo(result.totals().get("leaf")));
        assertEquals(0, new BigDecimal("30")
                .compareTo(result.totals().get("a")));
        assertFalse(result.truncated());
        assertEquals(6, result.lines().size());
    }

    @Test
    void effectiveDateResolvesVersionPerLevel() {
        publish("a", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 6, 30), edge("a", "leaf", "1"));
        publish("a", LocalDate.of(2026, 7, 1), null,
                edge("a", "leaf", "7"));
        publish("root", LocalDate.of(2026, 1, 1), null,
                edge("root", "a", "1"));
        var before = service.explode("t1", "structure", "root",
                LocalDate.of(2026, 6, 30), BigDecimal.ONE, null,
                null, true);
        var after = service.explode("t1", "structure", "root",
                LocalDate.of(2026, 7, 1), BigDecimal.ONE, null,
                null, true);
        assertEquals(0, BigDecimal.ONE
                .compareTo(before.totals().get("leaf")));
        assertEquals(0, new BigDecimal("7")
                .compareTo(after.totals().get("leaf")));
        // Trước mọi version: root là lá, không lỗi.
        var early = service.explode("t1", "structure", "root",
                LocalDate.of(2025, 1, 1), BigDecimal.ONE, null,
                null, true);
        assertEquals(1, early.lines().size());
        assertTrue(early.lines().get(0).leaf());
    }

    @Test
    void overlappingPublishedRangeRejected() {
        publish("a", LocalDate.of(2026, 1, 1), null,
                edge("a", "leaf", "1"));
        GraphVersion draft = service.createVersion("t1", "alice",
                "structure", new CreateVersion("a",
                        LocalDate.of(2026, 6, 1), null,
                        List.of(edge("a", "leaf", "2"))));
        DataGraphException ex = assertThrows(DataGraphException.class,
                () -> service.publishVersion("t1", "alice",
                        "structure", draft.id()));
        assertEquals(ErrorCodes.OVERLAP, ex.errorCode());
    }

    @Test
    void cycleRejectedAtCreateVersion() {
        publish("a", LocalDate.of(2026, 1, 1), null,
                edge("a", "b", "1"));
        DataGraphException ex = assertThrows(DataGraphException.class,
                () -> service.createVersion("t1", "alice",
                        "structure", new CreateVersion("b",
                                LocalDate.of(2026, 1, 1), null,
                                List.of(edge("b", "a", "1")))));
        assertEquals(ErrorCodes.CYCLE, ex.errorCode());
        // Tự tham chiếu cũng là chu trình.
        assertThrows(DataGraphException.class,
                () -> service.createVersion("t1", "alice",
                        "structure", new CreateVersion("a",
                                LocalDate.of(2027, 1, 1), null,
                                List.of(edge("a", "a", "1")))));
    }

    @Test
    void tenantIsolationFailClosed() {
        seedTree();
        assertThrows(DataGraphException.class,
                () -> service.getGraph("t2", "structure"));
        assertThrows(DataGraphException.class,
                () -> service.explode("t2", "structure", "root",
                        null, null, null, null, true));
        assertTrue(service.listGraphs("t2").isEmpty());
    }

    @Test
    void restrictedNodeMaskedWithoutSensitivePermission() {
        seedTree();
        var masked = service.explode("t1", "structure", "root",
                LocalDate.of(2026, 6, 1), BigDecimal.ONE, null,
                null, false);
        var secretLine = masked.lines().stream()
                .filter(l -> l.nodeKey().equals("secret"))
                .findFirst().orElseThrow();
        assertTrue(secretLine.masked());
        assertFalse(secretLine.label().contains("secret"));
        var nodes = service.listNodes("t1", "structure", "", 100,
                false);
        var secretNode = nodes.stream()
                .filter(n -> n.nodeKey().equals("secret"))
                .findFirst().orElseThrow();
        assertTrue(secretNode.masked());
        assertTrue(secretNode.attributes().isEmpty());
    }

    @Test
    void whereUsedWalksAncestorsWithQuantity() {
        seedTree();
        var result = service.whereUsed("t1", "structure", "leaf",
                LocalDate.of(2026, 6, 1), null, null, true);
        var ancestors = result.lines().stream()
                .map(l -> l.ancestorNodeKey()).distinct().toList();
        assertTrue(ancestors.containsAll(List.of("a", "b", "root")));
        var rootLine = result.lines().stream()
                .filter(l -> l.ancestorNodeKey().equals("root")
                        && l.path().contains("a"))
                .findFirst().orElseThrow();
        // root->a (2*1.5) -> leaf (3) = 9 cho 1 root.
        assertEquals(0, new BigDecimal("9")
                .compareTo(rootLine.cumulativeQuantity()));
    }

    @Test
    void deepGraphCappedNotStackOverflow() {
        service.createGraph("t1", "alice",
                new CreateGraph("deep", "Sâu", "contains", "item",
                        true));
        int depth = 200;
        for (int i = 0; i <= depth; i++) {
            service.upsertNode("t1", "alice", "deep",
                    new UpsertNode("n" + i, "N" + i, "item",
                            Sensitivity.NORMAL, Map.of()), true);
        }
        for (int i = 0; i < depth; i++) {
            GraphVersion v = service.createVersion("t1", "alice",
                    "deep", new CreateVersion("n" + i,
                            LocalDate.of(2026, 1, 1), null,
                            List.of(edge("n" + i, "n" + (i + 1),
                                    "1"))));
            service.publishVersion("t1", "alice", "deep", v.id());
        }
        var result = service.explode("t1", "deep", "n0",
                LocalDate.of(2026, 6, 1), BigDecimal.ONE, 10_000,
                10_000, true);
        assertTrue(result.truncated());
        assertEquals(DataGraphLimits.MAX_DEPTH + 1,
                result.lines().size());
    }

    @Test
    void snapshotPinsExplosionAndHash() {
        seedTree();
        var snapshot = service.createSnapshot("t1", "alice",
                "structure", new CreateSnapshot("root",
                        LocalDate.of(2026, 6, 1),
                        new BigDecimal("2"), "consumer-1"), true);
        var loaded = service.getSnapshot("t1", "structure",
                snapshot.id());
        assertEquals(snapshot.contentHash(), loaded.contentHash());
        assertEquals(0, new BigDecimal("58")
                .compareTo(loaded.explosion().totals().get("leaf")));
    }

    @Test
    void impactListsEdgeChangesAndAncestors() {
        seedTree();
        GraphVersion draft = service.createVersion("t1", "alice",
                "structure", new CreateVersion("a",
                        LocalDate.of(2027, 1, 1), null,
                        List.of(edge("a", "leaf", "9"))));
        var impact = service.impact("t1", "structure", draft.id(),
                true);
        assertTrue(impact.changes().stream().anyMatch(
                c -> c.childNodeKey().equals("leaf")
                        && c.change().equals("quantity")));
        assertTrue(impact.changes().stream().anyMatch(
                c -> c.childNodeKey().equals("secret")
                        && c.change().equals("removed")));
        assertTrue(impact.affectedAncestors().contains("root"));
    }

    @Test
    void publishedVersionImmutableAndValidation() {
        GraphVersion published = publish("a",
                LocalDate.of(2026, 1, 1), null, edge("a", "leaf", "1"));
        DataGraphException ex = assertThrows(DataGraphException.class,
                () -> service.publishVersion("t1", "alice",
                        "structure", published.id()));
        assertEquals(ErrorCodes.IMMUTABLE, ex.errorCode());
        // quantity âm / node không tồn tại / key xấu đều fail-closed.
        assertThrows(DataGraphException.class,
                () -> service.createVersion("t1", "alice",
                        "structure", new CreateVersion("b",
                                LocalDate.of(2026, 1, 1), null,
                                List.of(edge("b", "leaf", "-1")))));
        assertThrows(DataGraphException.class,
                () -> service.createVersion("t1", "alice",
                        "structure", new CreateVersion("b",
                                LocalDate.of(2026, 1, 1), null,
                                List.of(edge("b", "ghost", "1")))));
        assertThrows(DataGraphException.class,
                () -> service.createGraph("t1", "alice",
                        new CreateGraph("../evil", "X", "contains",
                                null, true)));
    }

    @Test
    void partialEdgeJsonDeserializes() throws Exception {
        // Client chỉ gửi childNodeKey + quantity: parent/factor/
        // sortOrder thiếu không được làm 400 (regression seed thật).
        var mapper = new tools.jackson.databind.ObjectMapper();
        var command = mapper.readValue(
                "{\"parentNodeKey\":\"a\","
                        + "\"effectiveFrom\":\"2026-01-01\","
                        + "\"edges\":[{\"childNodeKey\":\"leaf\","
                        + "\"quantity\":2}]}",
                CreateVersion.class);
        assertEquals("leaf", command.edges().get(0).childNodeKey());
        GraphVersion v = service.createVersion("t1", "alice",
                "structure", command);
        assertEquals(0, v.edges().get(0).sortOrderOrDefault());
    }

    @Test
    void pickerBuildsNestedTree() {
        seedTree();
        var picker = service.picker("t1", "structure", "root",
                LocalDate.of(2026, 6, 1), null, null, true);
        assertEquals("contains", picker.relationType());
        assertEquals(2, picker.root().children().size());
        assertEquals("a", picker.root().children().get(0).value());
        assertEquals(2,
                picker.root().children().get(0).children().size());
    }
}
