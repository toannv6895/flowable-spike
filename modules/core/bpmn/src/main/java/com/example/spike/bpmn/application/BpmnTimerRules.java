package com.example.spike.bpmn.application;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.example.spike.engineshared.api.ExpressionSyntaxChecker;

/**
 * Timer value rules of {@link BpmnValidator}: ISO-8601 duration/date/
 * cycle and cron lexical validation.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnTimerRules {

    private BpmnTimerRules() {
    }

    /**
     * ISO-8601 duration (PT4H, P1DT2H), period, date/time, repeating
     * cycle (R3/PT10H, R/2026-01-01T00:00:00Z/PT1H), a cron-like cycle,
     * or a ${...} expression that parses.
     */
    static boolean isValidTimerValue(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("${") || trimmed.startsWith("#{")) {
            return ExpressionSyntaxChecker.conditionProblem(trimmed)
                    .isEmpty();
        }
        if (trimmed.startsWith("R")) {
            String[] parts = trimmed.split("/");
            return parts.length >= 2
                    && parts[0].matches("R\\d*")
                    && isValidTimerValue(parts[parts.length - 1]);
        }
        try {
            java.time.Duration.parse(trimmed);
            return true;
        } catch (RuntimeException ignored) {
            // fall through to the other ISO-8601 shapes
        }
        try {
            java.time.Period.parse(trimmed);
            return true;
        } catch (RuntimeException ignored) {
            // fall through
        }
        for (java.time.format.DateTimeFormatter formatter : List.of(
                java.time.format.DateTimeFormatter.ISO_INSTANT,
                java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME,
                java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME,
                java.time.format.DateTimeFormatter.ISO_LOCAL_DATE)) {
            try {
                formatter.parse(trimmed);
                return true;
            } catch (RuntimeException ignored) {
                // try the next shape
            }
        }
        // Cron cycle (Flowable timeCycle accepts cron): 6-7 fields
        // (second minute hour day-of-month month day-of-week [year]),
        // each value inside its field domain — hour 25 is not a time.
        return isValidCron(trimmed);
    }

    static final int[][] CRON_RANGES = {
            {0, 59}, {0, 59}, {0, 23}, {1, 31}, {1, 12}, {1, 7},
            {1970, 2099}};

    static final Map<String, Integer> CRON_NAMES = Map.ofEntries(
            Map.entry("JAN", 1), Map.entry("FEB", 2), Map.entry("MAR", 3),
            Map.entry("APR", 4), Map.entry("MAY", 5), Map.entry("JUN", 6),
            Map.entry("JUL", 7), Map.entry("AUG", 8), Map.entry("SEP", 9),
            Map.entry("OCT", 10), Map.entry("NOV", 11),
            Map.entry("DEC", 12), Map.entry("SUN", 1), Map.entry("MON", 2),
            Map.entry("TUE", 3), Map.entry("WED", 4), Map.entry("THU", 5),
            Map.entry("FRI", 6), Map.entry("SAT", 7));

    static boolean isValidCron(String value) {
        String[] fields = value.trim().split("\\s+");
        if (fields.length < 6 || fields.length > 7) {
            return false;
        }
        for (int i = 0; i < fields.length; i++) {
            if (!isValidCronField(fields[i], CRON_RANGES[i][0],
                    CRON_RANGES[i][1])) {
                return false;
            }
        }
        return true;
    }

    static boolean isValidCronField(String field, int min, int max) {
        if (field.isEmpty()) {
            return false;
        }
        for (String part : field.split(",")) {
            String[] step = part.split("/", -1);
            if (step.length > 2 || step[0].isEmpty()
                    || (step.length == 2 && !isPositiveInt(step[1]))) {
                return false;
            }
            String base = step[0];
            if ("*".equals(base) || "?".equals(base)) {
                continue;
            }
            // Quartz specials: L, LW, 15W, 6L, 6#3.
            String special = base.toUpperCase(Locale.ROOT);
            if (special.matches("L|LW|\\d{1,2}W|\\d{1,2}L|\\d{1,2}#\\d")) {
                String digits = special.replaceAll("[^0-9]", "");
                if (!digits.isEmpty()
                        && !inRange(digits, min, Math.max(max, 31))) {
                    return false;
                }
                continue;
            }
            String[] range = base.split("-", -1);
            if (range.length > 2) {
                return false;
            }
            for (String endpoint : range) {
                Integer parsed = cronValue(endpoint);
                if (parsed == null || parsed < min || parsed > max) {
                    return false;
                }
            }
            if (range.length == 2
                    && cronValue(range[0]) > cronValue(range[1])) {
                return false;
            }
        }
        return true;
    }

    static Integer cronValue(String token) {
        Integer named = CRON_NAMES.get(token.toUpperCase(Locale.ROOT));
        if (named != null) {
            return named;
        }
        try {
            return Integer.parseInt(token);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean isPositiveInt(String token) {
        try {
            return Integer.parseInt(token) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static boolean inRange(String digits, int min, int max) {
        try {
            int value = Integer.parseInt(digits);
            return value >= min && value <= max;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
