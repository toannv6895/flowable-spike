package com.example.spike.audit.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AuditTask template resolution: {@code ${variable}} / {@code ${a.b}}
 * placeholders in content and payload values resolve against the
 * instance variables. A missing variable (or an unsupported
 * expression shape) resolves to empty/null instead of failing the
 * process/case — a business audit entry must never break the flow.
 * Secret-looking values are redacted downstream by
 * {@link UnifiedAuditService#recordScoped}.
 */
final class AuditTaskTemplate {

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\$\\{\\s*([A-Za-z_][\\w.]*)\\s*}");
    private static final Pattern WHOLE_PLACEHOLDER =
            Pattern.compile("^\\$\\{\\s*([A-Za-z_][\\w.]*)\\s*}$");
    private static final Pattern ANY_PLACEHOLDER =
            Pattern.compile("\\$\\{[^}]*}");

    private AuditTaskTemplate() {
    }

    /** Resolve every ${var} in text; missing/unsupported -> empty. */
    static String resolve(String text, Map<String, Object> variables) {
        if (text == null) {
            return null;
        }
        Matcher matcher = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            Object value = lookup(matcher.group(1), variables);
            matcher.appendReplacement(out, Matcher.quoteReplacement(
                    value == null ? "" : String.valueOf(value)));
        }
        matcher.appendTail(out);
        // Unsupported expression shapes (${a > 1}) drop to empty too.
        return ANY_PLACEHOLDER.matcher(out.toString()).replaceAll("");
    }

    /**
     * Payload spec "amount=${amount}; status; note=Approved ${by}":
     * a bare entry captures the variable of the same name, a whole
     * ${var} value keeps its typed value, other values resolve as
     * text. Missing variables land as null (marker), never throw.
     */
    static Map<String, Object> payload(String spec,
                                       Map<String, Object> variables) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (spec == null || spec.isBlank()) {
            return payload;
        }
        for (String part : spec.split("[;\\n]")) {
            String entry = part.trim();
            if (entry.isEmpty()) {
                continue;
            }
            int eq = entry.indexOf('=');
            if (eq < 0) {
                payload.put(entry, lookup(entry, variables));
                continue;
            }
            String key = entry.substring(0, eq).trim();
            String raw = entry.substring(eq + 1).trim();
            if (key.isEmpty()) {
                continue;
            }
            Matcher whole = WHOLE_PLACEHOLDER.matcher(raw);
            payload.put(key, whole.matches()
                    ? lookup(whole.group(1), variables)
                    : resolve(raw, variables));
        }
        return payload;
    }

    /** Dotted lookup into nested maps; null when any step is absent. */
    static Object lookup(String path, Map<String, Object> variables) {
        if (path == null || variables == null) {
            return null;
        }
        Object current = variables;
        for (String step : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)
                    || !map.containsKey(step)) {
                return null;
            }
            current = map.get(step);
        }
        return current;
    }
}
