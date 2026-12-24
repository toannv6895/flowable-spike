package com.example.spike.recordmodel.application;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.example.spike.expression.application.DefaultExpressionEngine;
import com.example.spike.recordmodel.api.DefinitionIssue;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Validator GĐ3: một trường một nguồn sự thật, scale/biên/guard
 * biến động, giới hạn rollup một cấp/filter, trần 8+8.
 */
class MovementRollupValidatorTest {

    private final DefaultExpressionEngine engine =
            new DefaultExpressionEngine();

    private RecordDefinitionValidator validator(
            Map<String, RecordTypeDefinition> definitions) {
        return new RecordDefinitionValidator(engine, engine,
                key -> Optional.ofNullable(definitions.get(
                        key.substring(key.indexOf('\n') + 1))));
    }

    private static FieldDef scalar(String name, String typeRef) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, false, false,
                false, false, false, null, null, null, null, null, null,
                null, null, Map.of(), null, true, false, null, null);
    }

    private static FieldDef movement(String name,
                                     FieldDef.MovementDef movement) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null, null,
                null, null, null, Map.of(), null, true, false, movement,
                null);
    }

    private static FieldDef rollup(String name, FieldDef.RollupDef rollup) {
        return new FieldDef(name, "decimal", FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null, null,
                null, null, null, Map.of(), null, true, false, null,
                rollup);
    }

    private static RecordTypeDefinition definition(String typeKey,
                                                   List<FieldDef> fields) {
        return new RecordTypeDefinition("tenant-a", typeKey, 1,
                RecordTypeDefinition.DefinitionStatus.DRAFT, null, fields,
                List.of("staff"), "active", null, Map.of());
    }

    private boolean hasError(List<DefinitionIssue> issues, String part) {
        return issues.stream().anyMatch(i ->
                i.severity() == DefinitionIssue.Severity.ERROR
                        && i.message().contains(part));
    }

    @Test
    void validMovementAndRollupPass() {
        RecordTypeDefinition source = definition("entry", List.of(
                new FieldDef("parentRef", "reference", FieldKind.REFERENCE,
                        false, false, false, false, false, null, null,
                        null, null, null, null,
                        new FieldDef.ReferenceDef("parent",
                                FieldDef.OnDeleteBehavior.BLOCK),
                        null, Map.of(), null, true, false, null, null),
                scalar("hours", "decimal"),
                scalar("status_note", "string")));
        RecordTypeDefinition parent = definition("parent", List.of(
                scalar("name", "string"),
                movement("balance", new FieldDef.MovementDef(2, "0", null,
                        "$balanceAfter >= 0", null, null, "enforce")),
                rollup("total", new FieldDef.RollupDef(
                        "inverseReference", "entry", "parentRef", null,
                        null, "sum", "hours", null, 2))));
        List<DefinitionIssue> issues = validator(
                Map.of("entry", source, "parent", parent))
                .validate(parent, null);
        assertFalse(issues.stream().anyMatch(i ->
                i.severity() == DefinitionIssue.Severity.ERROR),
                issues.toString());
    }

    @Test
    void movementScaleBoundsGuardChecked() {
        RecordTypeDefinition bad = definition("pool", List.of(
                movement("available", new FieldDef.MovementDef(null, "5",
                        "-1", "$balanceAfter >=", null, null, "sometimes"))));
        List<DefinitionIssue> issues = validator(Map.of())
                .validate(bad, null);
        assertTrue(hasError(issues, "scale 0..10"), issues.toString());
        assertTrue(hasError(issues, "minBalance"), issues.toString());
        assertTrue(hasError(issues, "maxBalance"), issues.toString());
        assertTrue(hasError(issues, "reversalGuard"), issues.toString());
        assertTrue(hasError(issues, "guard số dư"), issues.toString());
    }

    @Test
    void oneSourceOfTruthEnforced() {
        FieldDef both = new FieldDef("x", "decimal", FieldKind.SCALAR,
                false, false, false, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, true, false,
                new FieldDef.MovementDef(2, "0", null, null, null, null,
                        null),
                new FieldDef.RollupDef("inverseReference", "entry",
                        "parentRef", null, null, "sum", "hours", null, 2));
        List<DefinitionIssue> issues = validator(Map.of())
                .validate(definition("parent", List.of(both)), null);
        assertTrue(hasError(issues, "một nguồn sự thật"),
                issues.toString());
    }

    @Test
    void rollupLimitsChecked() {
        RecordTypeDefinition source = definition("entry", List.of(
                movement("balance", new FieldDef.MovementDef(2, "0", null,
                        null, null, null, null)),
                scalar("hours", "decimal")));
        RecordTypeDefinition parent = definition("parent", List.of(
                rollup("total", new FieldDef.RollupDef(
                        "inverseReference", "entry", "parentRef", null,
                        null, "sum", "balance", "$now > $now", 2)),
                rollup("badFn", new FieldDef.RollupDef(
                        "inverseReference", "entry", "parentRef", null,
                        null, "median", "hours", null, 2))));
        List<DefinitionIssue> issues = validator(
                Map.of("entry", source)).validate(parent, null);
        assertTrue(hasError(issues, "không tổng hợp trên trường"),
                issues.toString());
        assertTrue(hasError(issues, "$now"), issues.toString());
        assertTrue(hasError(issues, "hàm không hỗ trợ"),
                issues.toString());
    }

    @Test
    void guardScopeRejectsReferenceTraversalAggregateAndInput() {
        // QA F4: guard đọc qua reference/tổng hợp tập con/$input là
        // đọc ngoài tập tiền-khoá — cấm tại publish.
        RecordTypeDefinition customer = definition("customer", List.of(
                scalar("creditLimit", "decimal")));
        FieldDef customerRef = new FieldDef("customer", "reference",
                FieldKind.REFERENCE, false, false, false, false, false,
                null, null, null, null, null, null,
                new FieldDef.ReferenceDef("customer",
                        FieldDef.OnDeleteBehavior.BLOCK),
                null, Map.of(), null, true, false, null, null);
        for (String guard : List.of(
                "$balanceAfter <= $target.customer.creditLimit",
                "$balanceAfter <= customer.creditLimit",
                "$balanceAfter <= $input.limit")) {
            RecordTypeDefinition def = definition("account", List.of(
                    customerRef,
                    movement("used", new FieldDef.MovementDef(2, null,
                            null, guard, null, null, "enforce"))));
            List<DefinitionIssue> issues = validator(
                    Map.of("customer", customer)).validate(def, null);
            assertTrue(hasError(issues, "ngoài đích đã khoá"),
                    guard + " -> " + issues);
        }
        // Guard chỉ trường của đích + biến số dư: qua.
        RecordTypeDefinition ok = definition("account", List.of(
                customerRef, scalar("limit", "decimal"),
                movement("used", new FieldDef.MovementDef(2, null, null,
                        "$balanceAfter <= $target.limit", null, null,
                        "enforce"))));
        List<DefinitionIssue> issues = validator(
                Map.of("customer", customer)).validate(ok, null);
        assertFalse(hasError(issues, "ngoài đích đã khoá"),
                issues.toString());
    }

    @Test
    void movementRollupCapsChecked() {
        List<FieldDef> fields = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) {
            fields.add(movement("m" + i, new FieldDef.MovementDef(2, "0",
                    null, null, null, null, null)));
        }
        List<DefinitionIssue> issues = validator(Map.of())
                .validate(definition("pool", fields), null);
        assertTrue(hasError(issues, "trần là 8"), issues.toString());
    }
}
