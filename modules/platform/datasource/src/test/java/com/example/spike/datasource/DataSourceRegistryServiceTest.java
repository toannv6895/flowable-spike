package com.example.spike.datasource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.example.spike.datasource.api.AggregateRequest;
import com.example.spike.datasource.api.Capabilities;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceKind;
import com.example.spike.datasource.api.DataSourcePermissionGate;
import com.example.spike.datasource.api.DataSourceProvider;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.FilterNode;
import com.example.spike.datasource.api.FilterOp;
import com.example.spike.datasource.api.Masking;
import com.example.spike.datasource.api.PageRequest;
import com.example.spike.datasource.api.QueryRequest;
import com.example.spike.datasource.api.SortKey;
import com.example.spike.datasource.application.DataSourceRegistryService;
import com.example.spike.datasource.application.MaskingPolicy;
import com.example.spike.datasource.application.QueryValidator;
import com.example.spike.datasource.application.RowQueryEngine;

/** Contract gates: allowlist, masking oracle, page, aggregate. */
class DataSourceRegistryServiceTest {

    private final DataSourceActor actor =
            new DataSourceActor("tenant-a", "user-1", Set.of("staff"));

    private DataSourceDescriptor descriptor() {
        return new DataSourceDescriptor("system:task",
                DataSourceKind.SYSTEM_TASK, "Việc", "",
                List.of(
                        FieldDescriptor.text("id", "Mã"),
                        FieldDescriptor.text("title", "Tiêu đề"),
                        FieldDescriptor.text("status", "Trạng thái"),
                        FieldDescriptor.number("amount", "Số tiền"),
                        FieldDescriptor.text("email", "Email")
                                .masked(Masking.PARTIAL),
                        new FieldDescriptor("salary", "Lương",
                                com.example.spike.datasource.api.FieldType.NUMBER,
                                true, true, true, true, Masking.NONE,
                                "hr:salary:view")),
                Capabilities.rows(), null, 200, 1);
    }

    private DataSourceRegistryService registry(
            DataSourcePermissionGate gate) {
        DataSourceProvider provider = new DataSourceProvider() {
            @Override
            public List<DataSourceDescriptor> list(DataSourceActor a) {
                return List.of(descriptor(),
                        new DataSourceDescriptor("system:audit",
                                DataSourceKind.SYSTEM_AUDIT, "Audit", "",
                                List.of(FieldDescriptor.text("id", "Mã")),
                                Capabilities.rows(), "audit:audit:view",
                                200, 1));
            }

            @Override
            public List<Map<String, Object>> load(DataSourceActor a,
                    String sourceId, Map<String, Object> parameters,
                    int scanCap) {
                return List.of(
                        Map.of("id", "1", "title", "A", "status", "OPEN",
                                "amount", 10, "email", "an@example.com",
                                "salary", 100),
                        Map.of("id", "2", "title", "B", "status", "OPEN",
                                "amount", 2, "email", "binh@example.com",
                                "salary", 200),
                        Map.of("id", "3", "title", "C", "status", "DONE",
                                "amount", 7, "email", "cuong@example.com",
                                "salary", 300));
            }
        };
        ObjectProvider<DataSourcePermissionGate> gateProvider =
                new ObjectProvider<>() {
                    @Override
                    public DataSourcePermissionGate getObject() {
                        return gate;
                    }

                    @Override
                    public DataSourcePermissionGate getIfAvailable() {
                        return gate;
                    }
                };
        return new DataSourceRegistryService(List.of(provider), gateProvider,
                new QueryValidator(), new RowQueryEngine(),
                new MaskingPolicy());
    }

    @Test
    void catalogHidesForbiddenSourceAndField() {
        var catalog = registry((a, permission) -> false).catalog(actor);
        assertEquals(1, catalog.size());
        assertTrue(catalog.get(0).fields().stream()
                .noneMatch(f -> f.key().equals("salary")));
    }

    @Test
    void queryFiltersSortsPagesAndMasks() {
        var result = registry((a, permission) -> false).query(actor,
                "system:task", new QueryRequest(
                        List.of("id", "amount", "email"),
                        new FilterNode.Comparison("status", FilterOp.EQ,
                                "OPEN"),
                        List.of(new SortKey("amount", false)),
                        PageRequest.of(0, 1), null, Map.of()));
        assertEquals(2, result.total());
        assertEquals(1, result.rows().size());
        assertEquals("1", result.rows().get(0).get("id"));
        assertEquals("a***@example.com", result.rows().get(0).get("email"));
        assertTrue(result.hasMore());
        assertEquals("1", result.nextCursor());
    }

    @Test
    void maskedFieldCannotBeFilteredOrAggregated() {
        var service = registry((a, permission) -> false);
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of(),
                        new FilterNode.Comparison("email", FilterOp.EQ,
                                "an@example.com"),
                        List.of(), PageRequest.of(0, 10), null, Map.of())));
        assertThrows(DataSourceException.class, () -> service.aggregate(
                actor, "system:task", new AggregateRequest(
                        List.of("email"),
                        List.of(new AggregateRequest.Measure(
                                AggregateRequest.Function.COUNT, null, null)),
                        null, List.of(), PageRequest.of(0, 10), Map.of())));
    }

    @Test
    void unknownFieldAndOperatorAreExplicitErrors() {
        var service = registry((a, permission) -> false);
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of("nope"), null,
                        List.of(), PageRequest.of(0, 10), null, Map.of())));
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of(),
                        new FilterNode.Comparison("amount",
                                FilterOp.CONTAINS, "1"),
                        List.of(), PageRequest.of(0, 10), null, Map.of())));
    }

    @Test
    void aggregateOverWholeFilteredSet() {
        var result = registry((a, permission) -> false).aggregate(actor,
                "system:task", new AggregateRequest(
                        List.of("status"),
                        List.of(
                                new AggregateRequest.Measure(
                                        AggregateRequest.Function.COUNT,
                                        null, "count"),
                                new AggregateRequest.Measure(
                                        AggregateRequest.Function.SUM,
                                        "amount", "total")),
                        null,
                        List.of(new SortKey("status", true)),
                        PageRequest.of(0, 10), Map.of()));
        assertEquals(2, result.totalGroups());
        assertEquals(1L, result.rows().get(0).get("count"));
        assertEquals(2L, result.rows().get(1).get("count"));
        assertEquals("12", String.valueOf(result.rows().get(1).get("total")));
    }

    @Test
    void emptyActorFailsClosed() {
        assertThrows(DataSourceException.class,
                () -> new DataSourceActor("", "user-1", Set.of()));
        assertThrows(DataSourceException.class,
                () -> new DataSourceActor("tenant-a", "", Set.of()));
    }
}
