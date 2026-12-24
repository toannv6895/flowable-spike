package com.example.spike.recordmodel.domain;

import static com.example.spike.recordmodel.application.RecordModelTestFixtures.definition;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.example.spike.recordmodel.api.CompatibilityReport;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import org.junit.jupiter.api.Test;

/** Bảng phân loại thay đổi E5/P5.3: mỗi ô chính có một ca. */
class CompatibilityClassifierTest {

    private final CompatibilityClassifier classifier = new CompatibilityClassifier();

    private CompatibilityReport classify(RecordTypeDefinition next,
                                         RecordTypeDefinition previous) {
        return classifier.classify(next, previous, 10);
    }

    @Test
    void newTypeIsAdditive() {
        CompatibilityReport report = classify(
                definition("order", field("code", "string").build()), null);
        assertTrue(report.compatible());
        assertEquals(10, report.instanceCount());
    }

    @Test
    void addOptionalFieldIsAdditiveAddRequiredWithoutDefaultIsBreaking() {
        RecordTypeDefinition before = definition("order",
                field("code", "string").required().build());
        assertTrue(classify(definition("order",
                field("code", "string").required().build(),
                field("note", "string").build()), before).compatible());
        assertFalse(classify(definition("order",
                field("code", "string").required().build(),
                field("total", "decimal").required().build()), before).compatible());
        assertTrue(classify(definition("order",
                field("code", "string").required().build(),
                field("total", "decimal").required().defaultExpr("0").build()),
                before).compatible());
    }

    @Test
    void removeFieldAndChangeTypeAreBreakingWideningIsAdditive() {
        RecordTypeDefinition before = definition("order",
                field("code", "string").build(),
                field("qty", "integer").build());
        assertFalse(classify(definition("order",
                field("qty", "integer").build()), before).compatible());
        assertTrue(classify(definition("order",
                field("code", "string").build(),
                field("qty", "decimal").build()), before).compatible());
        assertFalse(classify(definition("order",
                field("code", "string").build(),
                field("qty", "string").build()), before).compatible());
    }

    @Test
    void tightenRequiredUniquePatternBoundsAreBreakingLoosenIsAdditive() {
        RecordTypeDefinition before = definition("order",
                field("code", "string").pattern("^A").build(),
                field("amount", "decimal").min("0").max("100").build());
        assertFalse(classify(definition("order",
                field("code", "string").required().pattern("^A").build(),
                field("amount", "decimal").min("0").max("100").build()),
                before).compatible());
        assertFalse(classify(definition("order",
                field("code", "string").pattern("^A").unique().build(),
                field("amount", "decimal").min("0").max("100").build()),
                before).compatible());
        assertFalse(classify(definition("order",
                field("code", "string").pattern("^AB").build(),
                field("amount", "decimal").min("0").max("100").build()),
                before).compatible());
        assertFalse(classify(definition("order",
                field("code", "string").pattern("^A").build(),
                field("amount", "decimal").min("10").max("100").build()),
                before).compatible());
        assertTrue(classify(definition("order",
                field("code", "string").build(),
                field("amount", "decimal").min("-5").max("200").build()),
                before).compatible());
    }

    @Test
    void computedChangeIsBreakingDefaultChangeIsAdditiveWithWarning() {
        RecordTypeDefinition before = definition("order",
                field("amount", "decimal").build(),
                field("total", "decimal").computedExpr("amount * 2").build(),
                field("note", "string").defaultExpr("'a'").build());
        CompatibilityReport computed = classify(definition("order",
                field("amount", "decimal").build(),
                field("total", "decimal").computedExpr("amount * 3").build(),
                field("note", "string").defaultExpr("'a'").build()), before);
        assertFalse(computed.compatible());
        CompatibilityReport defaulted = classify(definition("order",
                field("amount", "decimal").build(),
                field("total", "decimal").computedExpr("amount * 2").build(),
                field("note", "string").defaultExpr("'b'").build()), before);
        assertTrue(defaulted.compatible());
        assertFalse(defaulted.warnings().isEmpty());
    }

    @Test
    void indexFlagsAndAllowedGroupsAreAdditive() {
        RecordTypeDefinition before = definition("order",
                field("code", "string").build());
        RecordTypeDefinition next = new RecordTypeDefinition("tenant-a", "order", 0,
                RecordTypeDefinition.DefinitionStatus.DRAFT, "dict",
                List.of(field("code", "string").indexed().searchable().build()),
                List.of(), "ACTIVE", null, java.util.Map.of());
        CompatibilityReport report = classify(next, before);
        assertTrue(report.compatible());
        assertTrue(report.warnings().stream()
                .anyMatch(w -> w.contains("allowedGroups rỗng")));
    }

    @Test
    void referenceTargetAndOnDeleteChangeAreBreaking() {
        RecordTypeDefinition before = definition("order",
                field("customer", null).reference("customer").build());
        assertFalse(classify(definition("order",
                field("customer", null).reference("partner").build()),
                before).compatible());
    }

    @Test
    void addUniqueFieldWithDefaultIsBreaking() {
        RecordTypeDefinition before = definition("order",
                field("code", "string").build());
        assertFalse(classify(definition("order",
                field("code", "string").build(),
                field("seq", "string").unique().defaultExpr("'X'").build()),
                before).compatible());
        assertTrue(classify(definition("order",
                field("code", "string").build(),
                field("seq", "string").unique().build()), before).compatible());
    }
}
