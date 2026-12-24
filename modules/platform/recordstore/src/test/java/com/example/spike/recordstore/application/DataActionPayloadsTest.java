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
    }
}
