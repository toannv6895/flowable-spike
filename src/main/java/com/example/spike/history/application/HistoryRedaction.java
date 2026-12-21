package com.example.spike.history.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.databind.ObjectMapper;

/**
 * Redacts and caps decision inputs/outputs before they are stored in
 * decision_audit: secret-looking keys are masked, long strings and
 * collections are truncated, non-JSON values fall back to their
 * string form. Audit must never become a secret store.
 */
final class HistoryRedaction {

    static final String MASK = "***";
    static final int MAX_STRING = 500;
    static final int MAX_ENTRIES = 50;
    static final int MAX_JSON = 8000;
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i)password|passwd|pwd|secret|token|api[-_]?key"
                    + "|authorization|auth[-_]?header|credential"
                    + "|private[-_]?key|access[-_]?key|session|cookie"
                    + "|bearer|jwt");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private HistoryRedaction() {
    }

    static boolean isSecretKey(String key) {
        return key != null && SECRET_KEY.matcher(key).find();
    }

    static Object redactValue(String key, Object value) {
        if (isSecretKey(key)) {
            return MASK;
        }
        return redact(value, 0);
    }

    static Object redact(Object value, int depth) {
        if (value == null || value instanceof Number
                || value instanceof Boolean) {
            return value;
        }
        if (value instanceof CharSequence text) {
            String s = text.toString();
            return s.length() <= MAX_STRING ? s
                    : s.substring(0, MAX_STRING) + "…";
        }
        if (depth >= 3) {
            return String.valueOf(value);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            int count = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (count++ >= MAX_ENTRIES) {
                    out.put("…", "truncated");
                    break;
                }
                String key = String.valueOf(entry.getKey());
                out.put(key, redactValue(key, entry.getValue()));
            }
            return out;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> out = new ArrayList<>();
            int count = 0;
            for (Object item : iterable) {
                if (count++ >= MAX_ENTRIES) {
                    out.add("…");
                    break;
                }
                out.add(redact(item, depth + 1));
            }
            return out;
        }
        if (value instanceof Object[] array) {
            return redact(List.of(array), depth);
        }
        String s = String.valueOf(value);
        return s.length() <= MAX_STRING ? s
                : s.substring(0, MAX_STRING) + "…";
    }

    /** Redacted JSON text, capped; null in -> null out. */
    static String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            String json = MAPPER.writeValueAsString(redact(value, 0));
            return json.length() <= MAX_JSON ? json
                    : json.substring(0, MAX_JSON);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Parses stored JSON back for API views; raw text on failure. */
    static Object fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, Object.class);
        } catch (RuntimeException e) {
            return json;
        }
    }
}
