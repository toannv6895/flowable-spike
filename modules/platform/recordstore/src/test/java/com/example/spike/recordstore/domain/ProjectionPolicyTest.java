package com.example.spike.recordstore.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/** QA GĐ4 F9: taint trường suy diễn từ trường nhạy cảm. */
class ProjectionPolicyTest {

    private static FieldDef field(String name, boolean projectable,
                                  boolean sensitive, boolean searchable,
                                  String computed) {
        return new FieldDef(name, "text", FieldKind.SCALAR, false, false,
                false, searchable, false, null,
                computed == null ? null
                        : ExpressionSource.of(computed, 2),
                null, null, null, null, null, null, Map.of(), null,
                projectable, sensitive, null, null);
    }

    private static RecordTypeDefinition definition(
            List<FieldDef> fields) {
        return new RecordTypeDefinition("tenant-a", "asset", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                fields, List.of("staff"), "active", null, Map.of(),
                List.of());
    }

    @Test
    void computedFromSensitiveIsTaintedTransitively() {
        ProjectionPolicy policy = ProjectionPolicy.of(definition(List.of(
                field("name", true, false, true, null),
                field("salary", false, true, false, null),
                field("salaryBand", true, false, true, "salary / 1000"),
                field("bandLabel", true, false, true,
                        "'band-' + salaryBand"))), type -> null);
        assertTrue(policy.isHidden("salary"));
        assertTrue(policy.isHidden("salaryBand"));
        assertTrue(policy.isHidden("bandLabel"));
        assertFalse(policy.isProjectable("salaryBand"));
        Map<String, Object> filtered = policy.filterFields(Map.of(
                "name", "Máy bơm", "salary", "5000",
                "salaryBand", "5", "bandLabel", "band-5"));
        assertEquals(Map.of("name", "Máy bơm"), filtered);
        assertEquals(List.of("name"), policy.filterChangedFields(
                List.of("name", "salary", "salaryBand")));
        assertEquals("may bom", policy.searchText(filtered));
    }

    @Test
    void rollupFromSensitiveSourceIsTainted() {
        FieldDef total = new FieldDef("totalSalary", "decimal",
                FieldKind.SCALAR, false, false, false, false, true, null,
                null, null, null, null, null, null, null, Map.of(), null,
                true, false, null,
                new FieldDef.RollupDef("inverseReference", "employee",
                        "team", null, null, "sum", "salary", null, 2));
        RecordTypeDefinition employee = new RecordTypeDefinition(
                "tenant-a", "employee", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("salary", false, true, false, null)),
                List.of("hr"), "active", null, Map.of(), List.of());
        ProjectionPolicy policy = ProjectionPolicy.of(
                definition(List.of(total)),
                type -> "employee".equals(type) ? employee : null);
        assertTrue(policy.isHidden("totalSalary"));
    }

    @Test
    void normalizeStripsVietnameseDiacritics() {
        assertEquals("duong ong nuoc",
                ProjectionPolicy.normalize("Đường ống nước"));
    }
}
