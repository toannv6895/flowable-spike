package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Content profile for the flow-layout width solver: measured
 * formatted-value widths per table column from the rows that will
 * actually print (full dataset at export, sample rows at preview).
 *
 * <p>Rules by data kind, mirroring the wrap contract:
 * <ul>
 *   <li>formatted numbers/dates never wrap and never lose their
 *       tail, so their content width is the <b>maximum</b>
 *       formatted value (and the bold footer total when the
 *       column carries one); the solver may only shrink them to
 *       the scale-font floor, never clip a digit;</li>
 *   <li>wrapping text uses the <b>p95</b> value width (one long
 *       note must not starve every other column; it wraps), with
 *       the longest unbreakable token as its floor;</li>
 *   <li>clip/ellipsis/scale-font text uses the maximum, because
 *       those modes promise one line;</li>
 *   <li>masked fields profile as {@code ***} only: a width must
 *       never leak the length of a value the reader cannot see.</li>
 * </ul>
 *
 * <p>Profiling is capped: beyond {@link #MAX_PROFILE_ROWS} rows a
 * deterministic stride sample is measured, so a 100k-row export
 * pays a bounded, predictable cost. Widths are measured with the
 * print font at the default table cell size.
 */
public final class ReportContentProfile {

    public static final int MAX_PROFILE_ROWS = 20_000;
    private static final double FONT_PT =
            ReportFlowLayout.DEFAULT_TABLE_FONT_PT;

    /** Measured content for one column, all widths in mm and
     *  already including cell padding. */
    public record ColumnContent(double desiredMm, double floorMm,
                                boolean numeric) {
    }

    private ReportContentProfile() {
    }

    /**
     * Profiles every table in the definition.
     *
     * @return table element key to (column key to content);
     *         dynamic-template leaves are keyed by field key
     */
    public static Map<String, Map<String, ColumnContent>> profile(
            Map<String, Object> definition,
            List<Map<String, Object>> rows,
            Set<String> maskedFieldKeys) {
        Map<String, Map<String, ColumnContent>> out =
                new LinkedHashMap<>();
        if (rows == null || rows.isEmpty()) {
            return out;
        }
        List<Map<String, Object>> sample = strideSample(rows);
        Map<String, Map<String, Object>> fieldByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> field : allFields(definition)) {
            fieldByKey.putIfAbsent(str(field.get("key")), field);
        }
        for (Map<String, Object> band : list(definition.get("bands"))) {
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if (!"TABLE".equals(str(element.get("type")))) {
                    continue;
                }
                Map<String, Object> table = map(element.get("table"));
                if ("AUTHORED".equals(str(table.get("widthMode")))) {
                    continue;
                }
                double paddingMm =
                        ReportTableLayout.cellPaddingMm(table);
                Map<String, ColumnContent> byColumn =
                        new LinkedHashMap<>();
                for (Map<String, Object> column
                        : list(table.get("columns"))) {
                    if (Boolean.TRUE.equals(column.get("dynamic"))) {
                        for (Map<String, Object> field
                                : fieldByKey.values()) {
                            byColumn.put(str(field.get("key")),
                                    measure(column, field, sample,
                                            paddingMm,
                                            maskedFieldKeys));
                        }
                    } else {
                        Map<String, Object> expr =
                                map(column.get("expression"));
                        Map<String, Object> field = fieldByKey.get(
                                str(expr.get("ref")));
                        byColumn.put(str(column.get("key")),
                                measure(column, field, sample,
                                        paddingMm, maskedFieldKeys));
                    }
                }
                out.put(str(element.get("key")), byColumn);
            }
        }
        return out;
    }

    private static List<Map<String, Object>> strideSample(
            List<Map<String, Object>> rows) {
        if (rows.size() <= MAX_PROFILE_ROWS) {
            return rows;
        }
        int stride = (int) Math.ceil(
                (double) rows.size() / MAX_PROFILE_ROWS);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i += stride) {
            out.add(rows.get(i));
        }
        return out;
    }

    private static ColumnContent measure(
            Map<String, Object> column, Map<String, Object> field,
            List<Map<String, Object>> rows, double paddingMm,
            Set<String> maskedFieldKeys) {
        String fieldKey = field == null ? null : str(field.get("key"));
        String type = field == null ? null : str(field.get("type"));
        String format = str(column.get("format"));
        boolean numeric = "NUMBER".equals(type)
                || "MONEY".equals(type)
                || (format != null && (format.contains("#")
                        || format.contains("%")));
        boolean dated = "DATE".equals(type)
                || "DATETIME".equals(type)
                || (format != null && format.contains("yyyy"));
        String wrapMode = ReportTableLayout.wrapMode(column);
        boolean oneLine = numeric || dated
                || !"WRAP".equals(wrapMode);
        double columnPadding = ReportTableLayout.cellPaddingMm(
                column, paddingMm);
        if (fieldKey != null && maskedFieldKeys != null
                && maskedFieldKeys.contains(fieldKey)) {
            double masked = ReportTextMetrics.widthMm("***", false,
                    FONT_PT) + columnPadding;
            return new ColumnContent(masked, masked, numeric);
        }
        List<Double> widths = new ArrayList<>();
        double longestWordMm = 0;
        BigDecimal sum = BigDecimal.ZERO;
        boolean hasSum = false;
        for (Map<String, Object> row : rows) {
            Object value = fieldKey == null ? null : row.get(fieldKey);
            if (value == null) {
                continue;
            }
            if (value instanceof Number number) {
                sum = sum.add(new BigDecimal(number.toString()));
                hasSum = true;
            }
            String text = formatValue(value, format, type);
            if (text == null || text.isEmpty()) {
                continue;
            }
            widths.add(ReportTextMetrics.widthMm(text, false, FONT_PT)
                    + columnPadding);
            for (String word : text.split("\\s+")) {
                longestWordMm = Math.max(longestWordMm,
                        ReportTextMetrics.widthMm(word, false, FONT_PT)
                                + columnPadding);
            }
        }
        double headerMm = headerWidthMm(str(column.get("label")),
                columnPadding);
        if (widths.isEmpty()) {
            double floor = Math.max(5, Math.min(headerMm, 45));
            return new ColumnContent(floor, floor, numeric);
        }
        widths.sort(Double::compareTo);
        double desired = oneLine
                ? widths.get(widths.size() - 1)
                : widths.get(Math.min(widths.size() - 1,
                        (int) Math.ceil(widths.size() * 0.95) - 1));
        // Footer/group total prints bold in the same column: the
        // column must fit its own total, not only detail values.
        if (hasSum && (column.get("footerExpression") != null
                || column.get("groupFooterExpression") != null)) {
            String total = formatValue(sum, format, type);
            if (total != null) {
                desired = Math.max(desired,
                        ReportTextMetrics.widthMm(total, true, FONT_PT)
                                + columnPadding);
            }
        }
        desired = Math.max(desired, Math.min(headerMm, 45));
        double floor = numeric || dated
                // Scale-font floor: the compiler sets Jasper's
                // scale step limit to 0.3, so a number may shrink
                // to 45% of its measured width (about 4pt at the
                // 9pt cell default) before its tail could clip.
                // Extreme money therefore scales, never truncates.
                ? Math.max(10, desired * 0.45)
                // A long unbreakable token wraps by character in
                // print; its floor is capped so one token cannot
                // starve every other column.
                : Math.max(5, Math.min(28,
                        Math.min(longestWordMm, desired)));
        return new ColumnContent(round1(desired), round1(floor),
                numeric || dated);
    }

    /** Header desired width: full label when it fits a sane cap,
     *  else its longest word (the header then wraps). */
    private static double headerWidthMm(String label,
                                        double paddingMm) {
        if (label == null || label.isBlank()) {
            return 5;
        }
        double full = ReportTextMetrics.widthMm(label, true, FONT_PT)
                + paddingMm;
        if (full <= 45) {
            return full;
        }
        double longest = 0;
        for (String word : label.split("\\s+")) {
            longest = Math.max(longest, ReportTextMetrics.widthMm(
                    word, true, FONT_PT) + paddingMm);
        }
        return longest;
    }

    static String formatValue(Object value, String format,
                              String type) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            String pattern = format != null && format.contains("#")
                    ? format : "#,##0.##";
            DecimalFormatSymbols symbols =
                    DecimalFormatSymbols.getInstance(
                            Locale.forLanguageTag("vi-VN"));
            try {
                return new DecimalFormat(pattern, symbols)
                        .format(number);
            } catch (IllegalArgumentException e) {
                return number.toString();
            }
        }
        if (value instanceof Boolean bool) {
            return bool ? "Có" : "Không";
        }
        if (value instanceof LocalDate date) {
            return date.format(DateTimeFormatter.ofPattern(
                    format != null && format.contains("yyyy")
                            ? format : "dd/MM/yyyy"));
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.format(DateTimeFormatter.ofPattern(
                    format != null && format.contains("yyyy")
                            ? format : "dd/MM/yyyy HH:mm"));
        }
        return String.valueOf(value);
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static List<Map<String, Object>> allFields(
            Map<String, Object> definition) {
        List<Map<String, Object>> fields = new ArrayList<>(
                list(map(definition.get("dataset")).get("fields")));
        fields.addAll(list(map(map(definition.get("dataset"))
                .get("detail")).get("fields")));
        return fields;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map<?, ?>) {
                out.add((Map<String, Object>) item);
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value instanceof String text ? text : null;
    }
}
