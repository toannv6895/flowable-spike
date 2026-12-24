package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import org.junit.jupiter.api.Test;

/** Payload hash + validate lệnh hành động (ADR-0003). */
class DataActionPayloadsTest {

    private final ActorContext actor = new ActorContext("tenant-a",
            "user-1", Set.of("approver"), ActorContext.Source.API);
    private final UUID target = UUID.randomUUID();

    private DataActionCommand command(Map<String, Object> input,
                                      String key) {
        return new DataActionCommand("document.approve", 1,
                List.of("approver"), "document", target, 3L, input,
                List.of(new DataActionCommand.Step.TransitionStep(
                        "approve", null, null, null, "approve")),
                key, "corr-1");
    }

    @Test
    void hashStableAcrossKeyOrderAndNumberShape() {
        String a = DataActionPayloads.payloadHash(actor,
                command(Map.of("amount", new BigDecimal("10.0"),
                        "note", "x"), "key-0001"));
        String b = DataActionPayloads.payloadHash(actor,
                command(Map.of("note", "x", "amount", 10), "key-0002"));
        // Khoá idempotency/correlation không vào hash.
        assertEquals(a, b);
    }

    @Test
    void hashChangesWithActorInputAndStringVsNumber() {
        DataActionCommand base = command(Map.of("amount", 10), "key-0001");
        String hash = DataActionPayloads.payloadHash(actor, base);
        assertNotEquals(hash, DataActionPayloads.payloadHash(
                new ActorContext("tenant-a", "user-2", Set.of("approver"),
                        ActorContext.Source.API), base));
        assertNotEquals(hash, DataActionPayloads.payloadHash(actor,
                command(Map.of("amount", "10"), "key-0001")));
        assertNotEquals(hash, DataActionPayloads.payloadHash(actor,
                command(Map.of("amount", 11), "key-0001")));
    }

    @Test
    void validateRequiresIdempotencyKeyAndStepShape() {
        RecordStoreException missing = assertThrows(
                RecordStoreException.class, () -> DataActionPayloads
                        .validate(command(Map.of(), null)));
        assertEquals(ErrorCodes.ACTION_IDEMPOTENCY_KEY_REQUIRED,
                missing.errorCode());
        assertThrows(RecordStoreException.class, () -> DataActionPayloads
                .validate(command(Map.of(), "short")));
        DataActionCommand duplicate = new DataActionCommand(
                "document.approve", 1, List.of(), "document", target, null,
                Map.of(),
                List.of(new DataActionCommand.Step.AssertStep("check",
                                null, "true", "GUARD_X", null),
                        new DataActionCommand.Step.AssertStep("check",
                                null, "true", null, null)),
                "key-0001", null);
        assertThrows(RecordStoreException.class,
                () -> DataActionPayloads.validate(duplicate));
        DataActionPayloads.validate(command(Map.of(), "key-0001"));
    }

    private DataActionCommand forEachCommand(
            DataActionCommand.Step inner,
            DataActionCommand.ForEachSource source,
            Map<String, Object> input) {
        return new DataActionCommand("document.create", 1,
                List.of("staff"), "document", target, null, input,
                List.of(new DataActionCommand.Step.ForEachStep("lines",
                        null, source, inner)),
                "key-foreach", null);
    }

    @Test
    void validateForEachShape() {
        var create = new DataActionCommand.Step.CreateStep("lines", null,
                "document_line", null, null, null, null,
                Map.of("amount", new DataActionCommand.FieldValue
                        .ItemRef("amount")));
        var array = new DataActionCommand.ForEachSource.InputArray(
                "lines");
        DataActionPayloads.validate(forEachCommand(create, array,
                Map.of("lines", List.of(Map.of("amount", "1")))));
        // Lồng forEach, assert trong forEach, ItemRef ngoài forEach.
        assertThrows(RecordStoreException.class, () ->
                DataActionPayloads.validate(forEachCommand(
                        new DataActionCommand.Step.ForEachStep("lines",
                                null, array, create), array, Map.of())));
        assertThrows(RecordStoreException.class, () ->
                DataActionPayloads.validate(forEachCommand(
                        new DataActionCommand.Step.AssertStep("lines",
                                null, "true", null, null), array,
                        Map.of())));
        DataActionCommand itemOutside = new DataActionCommand(
                "note.create", 1, List.of("staff"), null, null, null,
                Map.of(),
                List.of(new DataActionCommand.Step.CreateStep("note",
                        null, "note", null, null, null, null,
                        Map.of("text", new DataActionCommand.FieldValue
                                .ItemRef("text")))),
                "key-item-out", null);
        assertThrows(RecordStoreException.class, () ->
                DataActionPayloads.validate(itemOutside));
        // targetId hằng / thiếu typeKey trong forEach update.
        assertThrows(RecordStoreException.class, () ->
                DataActionPayloads.validate(forEachCommand(
                        new DataActionCommand.Step.UpdateStep("lines",
                                null, "note", target, Map.of()), array,
                        Map.of())));
        assertThrows(RecordStoreException.class, () ->
                DataActionPayloads.validate(forEachCommand(
                        new DataActionCommand.Step.UpdateStep("lines",
                                null, null, null, Map.of()), array,
                        Map.of())));
        // businessKey hằng trong forEach create.
        assertThrows(RecordStoreException.class, () ->
                DataActionPayloads.validate(forEachCommand(
                        new DataActionCommand.Step.CreateStep("lines",
                                null, "document_line", null, null, "BK",
                                null, Map.of()), array, Map.of())));
        // stepId bước trong lệch, nguồn không phải mảng, 201 phần tử.
        assertThrows(RecordStoreException.class, () ->
                DataActionPayloads.validate(forEachCommand(
                        new DataActionCommand.Step.CreateStep("other",
                                null, "document_line", null, null, null,
                                null, Map.of()), array, Map.of())));
        assertThrows(RecordStoreException.class, () ->
                DataActionPayloads.validate(forEachCommand(create, array,
                        Map.of("lines", "không phải mảng"))));
        java.util.List<Object> many = new java.util.ArrayList<>();
        for (int i = 0; i < 201; i++) {
            many.add(Map.of("amount", "1"));
        }
        RecordStoreException governor = assertThrows(
                RecordStoreException.class, () -> DataActionPayloads
                        .validate(forEachCommand(create, array,
                                Map.of("lines", many))));
        assertEquals(ErrorCodes.ACTION_GOVERNOR_LIMIT,
                governor.errorCode());
    }

    @Test
    void hashDistinguishesForEachSourceAndItemRef() {
        var array = new DataActionCommand.ForEachSource.InputArray(
                "lines");
        var create = new DataActionCommand.Step.CreateStep("lines", null,
                "document_line", null, null, null, null,
                Map.of("amount", new DataActionCommand.FieldValue
                        .ItemRef("amount")));
        String base = DataActionPayloads.payloadHash(actor,
                forEachCommand(create, array, Map.of()));
        var otherField = new DataActionCommand.Step.CreateStep("lines",
                null, "document_line", null, null, null, null,
                Map.of("amount", new DataActionCommand.FieldValue
                        .ItemRef("total")));
        assertNotEquals(base, DataActionPayloads.payloadHash(actor,
                forEachCommand(otherField, array, Map.of())));
        assertNotEquals(base, DataActionPayloads.payloadHash(actor,
                forEachCommand(create,
                        new DataActionCommand.ForEachSource
                                .ChildCollection(null, null, "lines"),
                        Map.of())));
    }

    @Test
    void deterministicCreateIdScopedByKeyAndStep() {
        DataActionCommand command = command(Map.of(), "key-0001");
        assertEquals(DataActionPayloads.deterministicCreateId(actor,
                        command, "line"),
                DataActionPayloads.deterministicCreateId(actor, command,
                        "line"));
        assertNotEquals(DataActionPayloads.deterministicCreateId(actor,
                        command, "line"),
                DataActionPayloads.deterministicCreateId(actor,
                        command(Map.of(), "key-0002"), "line"));
        // Phần tử forEach: xác định theo chỉ số, khác nhau từng dòng.
        assertEquals(DataActionPayloads.deterministicCreateId(actor,
                        command, "line", 0),
                DataActionPayloads.deterministicCreateId(actor, command,
                        "line", 0));
        assertNotEquals(DataActionPayloads.deterministicCreateId(actor,
                        command, "line", 0),
                DataActionPayloads.deterministicCreateId(actor, command,
                        "line", 1));
    }
}
