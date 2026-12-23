package com.example.spike.form.application;

import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Engine variable maps rendered JSON-safe for form API responses. */
final class VariableViews {

    private VariableViews() {
    }

    static Map<String, Object> jsonSafeMap(Map<String, Object> variables) {
        Map<String, Object> view = new LinkedHashMap<>();
        if (variables != null) {
            variables.forEach((key, value) -> view.put(key, jsonSafe(value)));
        }
        return view;
    }

    private static Object jsonSafe(Object value) {
        if (value == null || value instanceof String || value instanceof Number
                || value instanceof Boolean || value instanceof Map || value instanceof List) {
            return value;
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof Instant instant) {
            return instant.toString();
        }
        return String.valueOf(value);
    }
}
