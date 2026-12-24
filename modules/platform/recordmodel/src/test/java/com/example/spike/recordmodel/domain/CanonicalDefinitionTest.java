package com.example.spike.recordmodel.domain;

import static com.example.spike.recordmodel.application.RecordModelTestFixtures.definition;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import org.junit.jupiter.api.Test;

class CanonicalDefinitionTest {

    @Test
    void hashIgnoresFieldListOrderAndGroupOrderButNotContent() {
        RecordTypeDefinition a = new RecordTypeDefinition("tenant-a", "order", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, "dict",
                List.of(field("code", "string").order(1).build(),
                        field("total", "decimal").order(2).build()),
                List.of("sales", "ops"), "ACTIVE", null, Map.of("vi", "Đơn"));
        RecordTypeDefinition b = new RecordTypeDefinition("tenant-b", "order", 7,
                RecordTypeDefinition.DefinitionStatus.RETIRED, "dict",
                List.of(field("total", "decimal").order(2).build(),
                        field("code", "string").order(1).build()),
                List.of("ops", "sales", "sales"), "ACTIVE", "ignored",
                Map.of("vi", "Đơn"));
        assertEquals(CanonicalDefinition.contentHash(a),
                CanonicalDefinition.contentHash(b));

        RecordTypeDefinition changed = new RecordTypeDefinition("tenant-a", "order", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, "dict",
                List.of(field("code", "string").order(1).required().build(),
                        field("total", "decimal").order(2).build()),
                List.of("sales", "ops"), "ACTIVE", null, Map.of("vi", "Đơn"));
        assertNotEquals(CanonicalDefinition.contentHash(a),
                CanonicalDefinition.contentHash(changed));
    }

    @Test
    void canonicalJsonIsSortedAndEscaped() {
        String json = CanonicalDefinition.canonicalJson(
                definition("order", field("code", "string").build()));
        assertTrue(json.startsWith("{\"allowedGroups\":[\"sales\"]"));
        assertTrue(json.contains("\"typeKey\":\"order\""));
        assertEquals(64, CanonicalDefinition.contentHash(
                definition("order", field("code", "string").build())).length());
    }
}
