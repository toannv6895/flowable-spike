package com.example.spike.datasource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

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
import com.example.spike.datasource.api.FieldType;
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

/**
 * Senior QA adversarial gates (ADR-0013): direct access to a forbidden
 * source, hidden-field oracle positions, unmask permission, caps and
 * duplicate registration fail closed with explicit errors.
 */
class DataSourceAdversarialTest {

    private final DataSourceActor actor =
            new DataSourceActor("tenant-a", "user-1", Set.of("staff"));

    private DataSourceDescriptor descriptor() {
        return new DataSourceDescriptor("system:task",
                DataSourceKind.SYSTEM_TASK, "Việc", "",
                List.of(
                        FieldDescriptor.text("id", "Mã"),
                        FieldDescriptor.text("status", "Trạng thái"),
                        FieldDescriptor.number("amount", "Số tiền"),
                        FieldDescriptor.text("email", "Email")
                                .masked(Masking.PARTIAL),
                        new FieldDescriptor("salary", "Lương", FieldType.NUMBER,
                                true, true, true, true, Masking.NONE,
                                "hr:salary:view")),
                Capabilities.rows(), null, 2, 1);
    }

    private DataSourceRegistryService registry(
            DataSourcePermissionGate gate, int rowCount) {
        DataSourceProvider provider = new DataSourceProvider() {
            @Override
            public List<DataSourceDescriptor> list(DataSourceActor a) {
                return List.of(descriptor(),
                        new DataSourceDescriptor("system:audit",
                                DataSourceKind.SYSTEM_AUDIT, "Audit", "",
                                List.of(FieldDescriptor.text("id", "Mã")),
                                Capabilities.rows(), "audit:log:view", 200, 1));
            }

            @Override
            public List<Map<String, Object>> load(DataSourceActor a,
                    String sourceId, Map<String, Object> parameters,
                    int scanCap) {
                List<Map<String, Object>> rows = new ArrayList<>();
                for (int i = 0; i < rowCount; i++) {
                    rows.add(Map.of("id", String.valueOf(i),
                            "status", i % 2 == 0 ? "OPEN" : "DONE",
                            "amount", i,
                            "email", "user" + i + "@example.com",
                            "salary", 100 + i));
                }
                return rows;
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
                new QueryValidator(), new RowQueryEngine(), new MaskingPolicy());
    }

    private DataSourceRegistryService registry(DataSourcePermissionGate gate) {
        return registry(gate, 5);
    }

    @Test
    void directQueryForbiddenSourceIs403() {
        var service = registry((a, permission) -> false);
        DataSourceException error = assertThrows(DataSourceException.class,
                () -> service.query(actor, "system:audit",
                        QueryRequest.firstPage(10)));
        assertEquals(403, error.getStatus());
        assertThrows(DataSourceException.class,
                () -> service.describe(actor, "system:audit"));
    }

    @Test
    void hiddenFieldBarredFromEveryQueryPosition() {
        var service = registry((a, permission) -> false);
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of("salary"), null,
                        List.of(), PageRequest.of(0, 10), null, Map.of())));
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of(),
                        new FilterNode.Comparison("salary", FilterOp.GT, 150),
                        List.of(), PageRequest.of(0, 10), null, Map.of())));
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of(), null,
                        List.of(new SortKey("salary", true)),
                        PageRequest.of(0, 10), null, Map.of())));
        assertThrows(DataSourceException.class, () -> service.aggregate(actor,
                "system:task", new AggregateRequest(List.of("salary"),
                        List.of(new AggregateRequest.Measure(
                                AggregateRequest.Function.COUNT, null, "n")),
                        null, List.of(), PageRequest.of(0, 10), Map.of())));
    }

    @Test
    void unmaskPermissionOpensMaskedValue() {
        var masked = registry((a, permission) -> false).query(actor,
                "system:task", new QueryRequest(List.of("email"), null,
                        List.of(), PageRequest.of(0, 1), null, Map.of()));
        assertEquals("u***@example.com", masked.rows().get(0).get("email"));
        assertEquals(List.of("email"), masked.maskedFields());
        var open = registry((a, permission) ->
                "datasource:field:unmask".equals(permission)).query(actor,
                "system:task", new QueryRequest(List.of("email"), null,
                        List.of(), PageRequest.of(0, 1), null, Map.of()));
        assertEquals("user0@example.com", open.rows().get(0).get("email"));
        assertTrue(open.maskedFields().isEmpty());
    }

    @Test
    void pageLimitCappedByDescriptorAndCursorPages() {
        var service = registry((a, permission) -> false);
        var first = service.query(actor, "system:task", new QueryRequest(
                List.of("id"), null, List.of(new SortKey("id", true)),
                PageRequest.of(0, 500), null, Map.of()));
        assertEquals(2, first.limit());
        assertEquals(2, first.rows().size());
        assertEquals(5, first.total());
        var second = service.query(actor, "system:task", new QueryRequest(
                List.of("id"), null, List.of(new SortKey("id", true)),
                new PageRequest(0, 2, first.nextCursor()), null, Map.of()));
        assertEquals("2", second.rows().get(0).get("id"));
    }

    @Test
    void scanCapIsExplicitNotSilentTruncation() {
        var service = registry((a, permission) -> false, 5001);
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", QueryRequest.firstPage(10)));
    }

    @Test
    void filterCapsAndShapesAreExplicit() {
        var service = registry((a, permission) -> false);
        List<Object> many = IntStream.range(0, 201)
                .mapToObj(String::valueOf).map(v -> (Object) v).toList();
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of(),
                        new FilterNode.Comparison("status", FilterOp.IN, many),
                        List.of(), PageRequest.of(0, 10), null, Map.of())));
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of(),
                        new FilterNode.Comparison("amount", FilterOp.RANGE,
                                List.of(1)),
                        List.of(), PageRequest.of(0, 10), null, Map.of())));
        FilterNode deep = new FilterNode.Comparison("status", FilterOp.EQ,
                "OPEN");
        for (int i = 0; i < 10; i++) {
            deep = new FilterNode.Not(deep);
        }
        FilterNode tooDeep = deep;
        assertThrows(DataSourceException.class, () -> service.query(actor,
                "system:task", new QueryRequest(List.of(), tooDeep,
                        List.of(), PageRequest.of(0, 10), null, Map.of())));
    }

    @Test
    void countDistinctAndMultiGroupAggregate() {
        var result = registry((a, permission) -> false).aggregate(actor,
                "system:task", new AggregateRequest(List.of("status"),
                        List.of(new AggregateRequest.Measure(
                                AggregateRequest.Function.COUNT_DISTINCT,
                                "amount", "distinctAmounts")),
                        null, List.of(new SortKey("status", true)),
                        PageRequest.of(0, 10), Map.of()));
        assertEquals(2, result.totalGroups());
        assertEquals(2L, result.rows().get(0).get("distinctAmounts"));
        assertEquals(3L, result.rows().get(1).get("distinctAmounts"));
    }

    @Test
    void duplicateSourceIdFailsClosed() {
        DataSourceProvider first = providerOf(descriptor());
        DataSourceProvider second = providerOf(descriptor());
        ObjectProvider<DataSourcePermissionGate> gateProvider =
                new ObjectProvider<>() {
                    @Override
                    public DataSourcePermissionGate getObject() {
                        return (a, permission) -> true;
                    }

                    @Override
                    public DataSourcePermissionGate getIfAvailable() {
                        return (a, permission) -> true;
                    }
                };
        var service = new DataSourceRegistryService(List.of(first, second),
                gateProvider, new QueryValidator(), new RowQueryEngine(),
                new MaskingPolicy());
        assertThrows(DataSourceException.class, () -> service.catalog(actor));
    }

    private DataSourceProvider providerOf(DataSourceDescriptor descriptor) {
        return new DataSourceProvider() {
            @Override
            public List<DataSourceDescriptor> list(DataSourceActor a) {
                return List.of(descriptor);
            }

            @Override
            public List<Map<String, Object>> load(DataSourceActor a,
                    String sourceId, Map<String, Object> parameters,
                    int scanCap) {
                return List.of();
            }
        };
    }
}
