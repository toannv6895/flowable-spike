package com.example.spike.report.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Literal-only report predicate (paired C5 F-C5-2): a definition
 * whose every element is static content (text, uploaded logo via
 * parameter, literal barcode/QR, shape, page number, parameter or
 * literal expressions) needs no dataset. Such a report may save,
 * preview and export with a blank dataset source and no declared
 * fields; the resolver returns zero rows (the compiler prints
 * ALL_SECTIONS_NO_DETAIL) and no dataset EXPORT/READ grant is
 * consulted because no record data can reach the output.
 *
 * <p>Fail-closed: any dataset dependency makes the predicate
 * false and the normal source/fields/EXPORT gates apply
 * unchanged. Dependencies are: a chosen source or declared
 * fields/detail/sort/filters, groups, views, a FIELD expression
 * anywhere (element, printWhen, conditional style, variable,
 * band), a {{placeholder}} in text, or a data-bound element type
 * (table/matrix/crosstab/chart/sparkline/map/subreport/SPI).
 * Masking is untouched: with no fields there is nothing to mask,
 * and a definition that names a field is never literal-only.
 */
public final class ReportLiteralOnly {

    private static final Set<String> DATA_BOUND_TYPES = Set.of(
            "TABLE", "MATRIX", "CROSSTAB", "CHART", "SPARKLINE",
            "MAP", "SUBREPORT", "SPI");

    private ReportLiteralOnly() {
    }

    public static boolean isLiteralOnly(Map<String, Object> definition) {
        if (definition == null) {
            return false;
        }
        Map<String, Object> dataset = map(definition.get("dataset"));
        if (dataset == null) {
            return false;
        }
        String sourceKey = str(dataset.get("sourceKey"));
        if (sourceKey != null && !sourceKey.isBlank()) {
            return false;
        }
        if (!list(dataset.get("fields")).isEmpty()
                || dataset.get("detail") != null
                || !list(dataset.get("sort")).isEmpty()
                || !list(dataset.get("filters")).isEmpty()) {
            return false;
        }
        if (!list(definition.get("groups")).isEmpty()
                || !list(definition.get("views")).isEmpty()) {
            return false;
        }
        for (Map<String, Object> variable
                : list(definition.get("variables"))) {
            if (expressionUsesField(map(variable.get("expression")))) {
                return false;
            }
        }
        for (Map<String, Object> band : list(definition.get("bands"))) {
            if (expressionUsesField(map(band.get("printWhen")))) {
                return false;
            }
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if (!elementIsLiteral(element)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Literal content authored in the DETAIL band (the designer
     * allows dropping logo/barcode/caption there) only prints if
     * the fill sees one row; ALL_SECTIONS_NO_DETAIL would silently
     * drop it (PAIRED28-C5 blank export). */
    public static boolean hasDetailContent(
            Map<String, Object> definition) {
        if (definition == null) {
            return false;
        }
        for (Map<String, Object> band : list(definition.get("bands"))) {
            if ("DETAIL".equals(str(band.get("type")))
                    && !list(band.get("elements")).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean elementIsLiteral(Map<String, Object> element) {
        if (element == null) {
            return false;
        }
        String type = str(element.get("type"));
        if (type == null || DATA_BOUND_TYPES.contains(type)) {
            return false;
        }
        if (expressionUsesField(map(element.get("expression")))
                || expressionUsesField(map(element.get("printWhen")))) {
            return false;
        }
        for (Map<String, Object> conditional
                : ReportTableSemantics.conditionalsOf(element)) {
            if (expressionUsesField(
                    map(conditional.get("expression")))) {
                return false;
            }
        }
        String text = str(element.get("text"));
        if (text != null && (ReportPlaceholder.malformed(text)
                || !ReportPlaceholder.fields(text).isEmpty())) {
            return false;
        }
        Map<String, Object> checkbox = map(element.get("checkbox"));
        String label = checkbox == null ? null : str(checkbox.get("label"));
        if (label != null && !ReportPlaceholder.fields(label).isEmpty()) {
            return false;
        }
        Map<String, Object> container = map(element.get("container"));
        if (container != null) {
            for (Map<String, Object> child
                    : list(container.get("children"))) {
                if (!elementIsLiteral(child)) {
                    return false;
                }
            }
            for (Map<String, Object> child
                    : list(container.get("elements"))) {
                if (!elementIsLiteral(child)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean expressionUsesField(
            Map<String, Object> expression) {
        if (expression == null) {
            return false;
        }
        if ("FIELD".equals(str(expression.get("kind")))) {
            return true;
        }
        for (Map<String, Object> arg : list(expression.get("args"))) {
            if (expressionUsesField(arg)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        return raw.stream()
                .filter(Map.class::isInstance)
                .map(item -> (Map<String, Object>) item)
                .toList();
    }

    private static String str(Object value) {
        return value instanceof String text ? text : null;
    }
}
