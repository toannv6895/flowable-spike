package com.example.spike.engineshared.api;

import tools.jackson.databind.JsonNode;

/**
 * Small read helpers over editor content JSON, shared by the
 * validators (step 7c2: publicised to engineshared.api because design
 * simulation is a measured cross-module user; step 7d moves this
 * utility to engineshared.api unchanged, consumer allowlist
 * {modeling, design}).
 */
public final class JsonNodes {

    private JsonNodes() {
    }

    public static boolean isObject(JsonNode node) {
        return node != null && node.isObject();
    }

    /** Array field, or null when absent/not an array. */
    public static JsonNode array(JsonNode node, String field) {
        if (!isObject(node)) {
            return null;
        }
        JsonNode value = node.get(field);
        return value != null && value.isArray() ? value : null;
    }

    public static int size(JsonNode array) {
        return array == null ? 0 : array.size();
    }

    /** Trimmed string field, or null when absent/not a string/blank. */
    public static String text(JsonNode node, String field) {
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
