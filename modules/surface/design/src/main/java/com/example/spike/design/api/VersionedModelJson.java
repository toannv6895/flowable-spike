package com.example.spike.design.api;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * JSON field helpers shared by the versioned model-type modules
 * (step 6b B2): blank-safe text and string-list extraction with the
 * exact semantics the shared definition service always had, so
 * runtime services do not reach into design application internals
 * for two pure functions.
 */
public final class VersionedModelJson {

    private VersionedModelJson() {
    }

    public static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank() ? value.asText() : null;
    }

    public static List<String> stringList(JsonNode node, String field) {
        List<String> values = new ArrayList<>();
        JsonNode array = node == null ? null : node.get(field);
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                if (item.isString() && !item.asText().isBlank()) {
                    values.add(item.asText());
                }
            }
        }
        return values;
    }
}
