package com.example.spike.modeling.application;

import tools.jackson.databind.JsonNode;

/** Small read helpers over editor content JSON, shared by the validators. */
final class JsonNodes {

    private JsonNodes() {
    }

    static boolean isObject(JsonNode node) {
        return node != null && node.isObject();
    }

    /** Array field, or null when absent/not an array. */
    static JsonNode array(JsonNode node, String field) {
        if (!isObject(node)) {
            return null;
        }
        JsonNode value = node.get(field);
        return value != null && value.isArray() ? value : null;
    }

    static int size(JsonNode array) {
        return array == null ? 0 : array.size();
    }

    /** Trimmed string field, or null when absent/not a string/blank. */
    static String text(JsonNode node, String field) {
        if (!isObject(node)) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isString()) {
            return null;
        }
        String text = value.asString().trim();
        return text.isEmpty() ? null : text;
    }
}
