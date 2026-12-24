package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.spike.engineshared.api.RecordActionPort;
import com.example.spike.engineshared.api.RecordPortException;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * Lát B2 field-first: adapter platform chạy hành động đã publish
 * qua executor hiện có với actor hệ thống đúng tenant, và nạp
 * field bản ghi fail-closed khi bản ghi/field không thuộc tenant.
 */
class RecordPortAdapterTest {

    @Test
    void executeDelegatesToPublishedActionExecutor() {
        UUID targetId = UUID.randomUUID();
        ActorContext[] actor = new ActorContext[1];
        DataActionDefinitionService actions =
                new DataActionDefinitionService(null, null, null,
                        null) {
                    @Override
                    public DataActionResult execute(
                            ActorContext a, String actionKey,
                            ExecuteRequest request,
                            String idempotencyKey) {
                        actor[0] = a;
                        assertEquals("stock.issue", actionKey);
                        assertEquals(targetId, request.targetId());
                        assertEquals("proc-1:act", idempotencyKey);
                        return new DataActionResult(
                                UUID.randomUUID(), actionKey, 1,
                                DataActionResult.Status.SUCCEEDED,
                                false,
                                new DataActionResult.RecordRef(
                                        "order", targetId, "open",
                                        3),
                                List.of(), List.of(), List.of(),
                                List.of(), List.of(),
                                Instant.now(), Instant.now());
                    }
                };
        RecordPortAdapter adapter = new RecordPortAdapter(actions,
                store(null, null));
        RecordActionPort.Result result = adapter.execute(
                new RecordActionPort.Command("tenant-a",
                        "stock.issue", targetId, Map.of(),
                        "proc-1:act", "proc-1"));
        assertEquals("tenant-a", actor[0].tenantId());
        assertEquals(ActorContext.Source.PROCESS,
                actor[0].source());
        assertEquals("order", result.targetTypeKey());
    }

    @Test
    void loadFieldReadsDeclaredFieldOnly() {
        UUID recordId = UUID.randomUUID();
        RecordView record = new RecordView(recordId, "tenant-a",
                "order", 1, null, null, null, null, "open",
                Map.of("total", "250"), 1, Instant.now(), "u",
                Instant.now(), "u", null);
        FieldDef total = new FieldDef("total", "decimal", null,
                false, false, false, false, false, null, null,
                null, null, null, null, null, null, null, null,
                false, false, null, null);
        RecordTypeDefinition definition =
                new RecordTypeDefinition("tenant-a", "order", 1,
                        RecordTypeDefinition.DefinitionStatus
                                .PUBLISHED,
                        null, List.of(total), List.of(), "open",
                        "hash", Map.of());
        RecordPortAdapter adapter = new RecordPortAdapter(null,
                store(record, definition));
        assertEquals("250", adapter.loadField("tenant-a",
                "order", recordId, "total"));
        assertThrows(RecordPortException.class, () ->
                adapter.loadField("tenant-a", "order", recordId,
                        "secret"));
    }

    @Test
    void loadFieldOtherTenantFailsClosed() {
        RecordPortAdapter adapter = new RecordPortAdapter(null,
                store(null, null));
        RecordPortException error = assertThrows(
                RecordPortException.class, () ->
                        adapter.loadField("tenant-b", "order",
                                UUID.randomUUID(), "total"));
        assertEquals(RecordPortException.RECORD_NOT_FOUND,
                error.code());
    }

    private RecordStore store(RecordView record,
                              RecordTypeDefinition definition) {
        return (RecordStore) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "get" -> Optional.ofNullable(record);
                    case "definition" ->
                            Optional.ofNullable(definition);
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }
}
