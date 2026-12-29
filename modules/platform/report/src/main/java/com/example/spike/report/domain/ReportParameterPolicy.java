package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Parameter policy for one render: only parameters the definition
 * declares may be supplied, values are scalar and coerced by the
 * declared type, enum values must come from the declared options,
 * required parameters must be present (or carry a declared
 * default), and reserved system names can never be declared or
 * supplied — a caller must not override JasperReports system
 * parameters ({@code REPORT_LOCALE}, {@code REPORT_DATA_SOURCE},
 * class loader, connection…) or smuggle identity
 * ({@code tenantId}, {@code userId}, {@code groups}) into the
 * dataset query through a parameter.
 *
 * <p>A parameter may declare a dataset filter binding
 * ({@code filter: {field, op}}); the bound value then becomes a
 * typed comparison in the server-side dataset query, AND-combined
 * with the data layer's own tenant/RBAC/ABAC predicate. The field
 * must be a declared dataset field and the operator allowlisted;
 * the value is bound, never concatenated.
 *
 * <p>Audit representation never carries raw values: sensitive
 * parameters are fully masked, others appear as a short hash
 * fingerprint so equal values correlate without disclosure.
 */
public final class ReportParameterPolicy {

    /** JasperReports built-ins plus identity names: never parameters. */
    public static final Set<String> RESERVED = Set.of(
            "REPORT_CONTEXT", "REPORT_PARAMETERS_MAP", "JASPER_REPORT",
            "JASPER_REPORTS_CONTEXT", "REPORT_CONNECTION",
            "REPORT_DATA_SOURCE", "REPORT_SCRIPTLET", "REPORT_LOCALE",
            "REPORT_RESOURCE_BUNDLE", "REPORT_TIME_ZONE",
            "REPORT_FORMAT_FACTORY", "REPORT_CLASS_LOADER",
            "REPORT_URL_HANDLER_FACTORY", "REPORT_FILE_RESOLVER",
            "REPORT_TEMPLATES", "REPORT_VIRTUALIZER",
            "REPORT_MAX_COUNT", "REPOSITORY_CONTEXT", "SORT_FIELDS",
            "FILTER", "IS_IGNORE_PAGINATION", "MAX_PAGE_HEIGHT",
            "MAX_PAGE_WIDTH",
            "tenantId", "tenant", "userId", "user", "groups",
            "actor", "definition", "parameters", "format", "action");

    public static final Set<String> TYPES = Set.of(
            "STRING", "NUMBER", "BOOLEAN", "DATE", "DATETIME",
            "ENUM", "RECORD_REF", "IMAGE_REF", "DATE_RANGE");

    public static final Set<String> FILTER_OPS = Set.of(
            "EQ", "NE", "LT", "LTE", "GT", "GTE",
            "CONTAINS", "STARTS_WITH", "IN", "RANGE");

    /** Types that may bind a list of values (multi-select). */
    public static final Set<String> MULTI_TYPES = Set.of(
            "ENUM", "STRING", "NUMBER", "RECORD_REF");

    public static final int MAX_MULTI_VALUES = 100;

    /** Parameter refused: invalid input, never a permission issue. */
    public static final class InvalidParameter
            extends RuntimeException {
        public InvalidParameter(String message) {
            super(message);
        }
    }

    /** One typed dataset filter comparison derived from a parameter. */
    public record FilterBinding(String field, String op, Object value) {
    }

    /**
     * Bound parameters: coerced values for the renderer, filter
     * bindings for the dataset query, masked text for audit.
     */
    public record Bound(Map<String, Object> values,
                        List<FilterBinding> filters,
                        String maskedForAudit) {
    }

    private ReportParameterPolicy() {
    }

    public static boolean isReserved(String key) {
        return key != null && (RESERVED.contains(key)
                || key.startsWith("REPORT_"));
    }

    /**
     * Binds supplied values against the definition's declarations.
     * Fail-closed: undeclared, reserved, non-scalar, mistyped,
     * out-of-options or missing-required all refuse.
     */
    @SuppressWarnings("unchecked")
    public static Bound bind(Map<String, Object> definition,
                             Map<String, Object> supplied) {
        Map<String, Map<String, Object>> declared =
                new LinkedHashMap<>();
        if (definition.get("parameters") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> param) {
                    String key = String.valueOf(param.get("key"));
                    if (isReserved(key)) {
                        throw new InvalidParameter(
                                "Tham số báo cáo dùng tên hệ thống: "
                                        + key);
                    }
                    declared.put(key, (Map<String, Object>) param);
                }
            }
        }
        Map<String, Object> given = supplied == null
                ? Map.of() : supplied;
        for (String key : given.keySet()) {
            if (isReserved(key) || !declared.containsKey(key)) {
                throw new InvalidParameter(
                        "Tham số báo cáo không hợp lệ: " + key);
            }
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> entry
                : declared.entrySet()) {
            String key = entry.getKey();
            Map<String, Object> param = entry.getValue();
            Object raw = given.containsKey(key) ? given.get(key)
                    : param.get("defaultValue");
            if (isEmptySupplied(raw)) {
                // QA MISSING F-02: "" is the prompt state's
                // "not chosen yet" (cascade child before its
                // parent, cleared select/date). It means unset,
                // exactly like null/omitted — never an
                // out-of-options value. A supplied "" does not
                // fall back to the declared default: clearing a
                // defaulted parameter is a deliberate unset.
                raw = null;
            }
            if (raw == null) {
                if (Boolean.TRUE.equals(param.get("required"))) {
                    throw new InvalidParameter(
                            "Thiếu tham số bắt buộc: " + key);
                }
                continue;
            }
            Object coerced = coerceValue(key, param, raw);
            if (Boolean.TRUE.equals(param.get("required"))
                    && coerced instanceof List<?> list
                    && (list.isEmpty()
                            || list.stream().allMatch(
                                    item -> item == null))) {
                throw new InvalidParameter(
                        "Thiếu tham số bắt buộc: " + key);
            }
            values.put(key, coerced);
        }
        validateCascade(declared, values);
        List<FilterBinding> filters = new ArrayList<>();
        List<String> masked = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> entry
                : declared.entrySet()) {
            String key = entry.getKey();
            if (!values.containsKey(key)) {
                continue;
            }
            Map<String, Object> param = entry.getValue();
            Object coerced = values.get(key);
            masked.add(key + "=" + (Boolean.TRUE.equals(
                    param.get("sensitive")) ? "***"
                    : "sha256:" + ReportContentHash
                            .fingerprint(coerced)));
            if (param.get("filter") instanceof Map<?, ?> filter) {
                String field = String.valueOf(filter.get("field"));
                String op = String.valueOf(filter.get("op"));
                if (!FILTER_OPS.contains(op)) {
                    throw new InvalidParameter(
                            "Toán tử lọc tham số không hợp lệ: "
                                    + key);
                }
                filters.addAll(filterBindings(key, param, field,
                        op, coerced));
            }
        }
        return new Bound(values, List.copyOf(filters),
                String.join(",", masked));
    }

    /**
     * Empty supplied scalar = unset: "" is the prompt state
     * for "not chosen yet" on every scalar type. Structured
     * values stay strict — an empty DATE_RANGE map/range
     * still refuses in {@link #dateRange} (the prompt omits
     * an untouched range instead of sending one), and a
     * multi-select list carrying "" is a malformed selection,
     * not an unset (an empty list already restricts nothing).
     */
    public static boolean isEmptySupplied(Object raw) {
        return "".equals(raw);
    }

    /** Query comparison value: decimals/dates as exact strings. */
    private static Object queryValue(Object coerced) {
        if (coerced instanceof List<?> list) {
            return list.stream().map(ReportParameterPolicy::queryValue)
                    .toList();
        }
        if (coerced instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (coerced instanceof LocalDate
                || coerced instanceof LocalDateTime) {
            return coerced.toString();
        }
        return coerced;
    }

    public static boolean isMulti(Map<String, Object> param) {
        return Boolean.TRUE.equals(param.get("multiValue"));
    }

    /**
     * Filter bindings for one bound parameter. Multi-select must
     * declare IN and date-range must declare RANGE; a scalar must
     * declare neither — a mismatched declaration fails closed
     * instead of silently filtering by the wrong operator. An
     * empty multi-select restricts nothing.
     */
    private static List<FilterBinding> filterBindings(
            String key, Map<String, Object> param, String field,
            String op, Object coerced) {
        if ("DATE_RANGE".equals(String.valueOf(param.get("type")))) {
            if (!"RANGE".equals(op)) {
                throw new InvalidParameter(
                        "Tham số khoảng ngày phải lọc RANGE: " + key);
            }
            List<?> range = (List<?>) coerced;
            Object from = range.get(0);
            Object to = range.get(1);
            if (from != null && to != null) {
                return List.of(new FilterBinding(field, "RANGE",
                        queryValue(coerced)));
            }
            return from != null
                    ? List.of(new FilterBinding(field, "GTE",
                            queryValue(from)))
                    : List.of(new FilterBinding(field, "LTE",
                            queryValue(to)));
        }
        if (isMulti(param)) {
            if (!"IN".equals(op)) {
                throw new InvalidParameter(
                        "Tham số chọn nhiều phải lọc IN: " + key);
            }
            List<?> list = (List<?>) coerced;
            return list.isEmpty() ? List.of()
                    : List.of(new FilterBinding(field, "IN",
                            queryValue(coerced)));
        }
        if ("IN".equals(op) || "RANGE".equals(op)) {
            throw new InvalidParameter(
                    "Toán tử lọc tham số không hợp lệ: " + key);
        }
        return List.of(new FilterBinding(field, op,
                queryValue(coerced)));
    }

    /**
     * Cascade gate: a child parameter supplied without its parent,
     * or with a value whose declared option belongs to another
     * parent value, is refused. Parent multi-select allows any of
     * its bound values.
     */
    private static void validateCascade(
            Map<String, Map<String, Object>> declared,
            Map<String, Object> values) {
        for (Map.Entry<String, Map<String, Object>> entry
                : declared.entrySet()) {
            String key = entry.getKey();
            Map<String, Object> param = entry.getValue();
            Object dependsOn = param.get("dependsOn");
            if (dependsOn == null) {
                continue;
            }
            String parentKey = String.valueOf(dependsOn);
            if (!declared.containsKey(parentKey)
                    || parentKey.equals(key)) {
                throw new InvalidParameter(
                        "Tham số phụ thuộc không hợp lệ: " + key);
            }
            if (!values.containsKey(key)) {
                continue;
            }
            if (!values.containsKey(parentKey)) {
                throw new InvalidParameter(
                        "Tham số " + key + " cần chọn "
                                + parentKey + " trước");
            }
            Set<String> parentValues = new java.util.LinkedHashSet<>();
            Object parent = values.get(parentKey);
            if (parent instanceof List<?> list) {
                list.forEach(item -> parentValues.add(
                        ReportAggregateMath.canonical(item)));
            } else {
                parentValues.add(
                        ReportAggregateMath.canonical(parent));
            }
            List<Object> childValues = values.get(key)
                    instanceof List<?> list
                    ? new ArrayList<>(list)
                    : List.of(values.get(key));
            if (!(param.get("options") instanceof List<?> options)
                    || options.isEmpty()) {
                throw new InvalidParameter(
                        "Tham số phụ thuộc chưa khai lựa chọn: "
                                + key);
            }
            for (Object child : childValues) {
                boolean allowed = options.stream().anyMatch(item ->
                        item instanceof Map<?, ?> option
                                && ReportAggregateMath.canonical(
                                        option.get("value")).equals(
                                        ReportAggregateMath
                                                .canonical(child))
                                && option.get("parentValue") != null
                                && parentValues.contains(
                                        ReportAggregateMath.canonical(
                                                option.get(
                                                        "parentValue"))));
                if (!allowed) {
                    throw new InvalidParameter(
                            "Giá trị tham số " + key
                                    + " không thuộc lựa chọn của "
                                    + parentKey);
                }
            }
        }
    }

    /** Multi-select / date-range / scalar dispatch. */
    private static Object coerceValue(String key,
                                      Map<String, Object> param,
                                      Object raw) {
        String type = String.valueOf(param.get("type"));
        if ("DATE_RANGE".equals(type)) {
            if (isMulti(param)) {
                throw new InvalidParameter(
                        "Tham số khoảng ngày không chọn nhiều: "
                                + key);
            }
            return dateRange(key, raw);
        }
        if (isMulti(param)) {
            if (!MULTI_TYPES.contains(type)) {
                throw new InvalidParameter(
                        "Kiểu tham số không chọn nhiều được: "
                                + key);
            }
            if (!(raw instanceof List<?> list)) {
                throw new InvalidParameter(
                        "Tham số chọn nhiều cần danh sách: " + key);
            }
            if (list.size() > MAX_MULTI_VALUES) {
                throw new InvalidParameter(
                        "Tham số chọn nhiều quá "
                                + MAX_MULTI_VALUES + " giá trị: "
                                + key);
            }
            List<Object> out = new ArrayList<>();
            Set<String> seen = new java.util.LinkedHashSet<>();
            for (Object item : list) {
                if (item == null) {
                    throw new InvalidParameter(
                            "Tham số báo cáo không hợp lệ: " + key);
                }
                Object coerced = coerce(key, param, item);
                if (seen.add(ReportAggregateMath
                        .canonical(coerced))) {
                    out.add(coerced);
                }
            }
            return List.copyOf(out);
        }
        return coerce(key, param, raw);
    }

    /**
     * DATE_RANGE value: {@code {from, to}} or {@code [from, to]},
     * at least one bound present, from &lt;= to. Returns a
     * two-element list with null for an open bound.
     */
    public static List<LocalDate> dateRange(String key, Object raw) {
        Object fromRaw;
        Object toRaw;
        if (raw instanceof Map<?, ?> map) {
            if (!Set.of("from", "to").containsAll(map.keySet()
                    .stream().map(String::valueOf).toList())) {
                throw new InvalidParameter(
                        "Khoảng ngày không hợp lệ: " + key);
            }
            fromRaw = map.get("from");
            toRaw = map.get("to");
        } else if (raw instanceof List<?> list
                && list.size() == 2) {
            fromRaw = list.get(0);
            toRaw = list.get(1);
        } else {
            throw new InvalidParameter(
                    "Khoảng ngày cần {from, to}: " + key);
        }
        LocalDate from = dateBound(key, fromRaw);
        LocalDate to = dateBound(key, toRaw);
        if (from == null && to == null) {
            throw new InvalidParameter(
                    "Khoảng ngày trống: " + key);
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidParameter(
                    "Khoảng ngày bắt đầu sau kết thúc: " + key);
        }
        List<LocalDate> out = new ArrayList<>();
        out.add(from);
        out.add(to);
        return java.util.Collections.unmodifiableList(out);
    }

    private static LocalDate dateBound(String key, Object raw) {
        if (raw == null || "".equals(raw)) {
            return null;
        }
        if (raw instanceof LocalDate date) {
            return date;
        }
        if (raw instanceof LocalDateTime time) {
            return time.toLocalDate();
        }
        try {
            return LocalDate.parse(
                    String.valueOf(raw).trim().substring(0, 10));
        } catch (RuntimeException e) {
            throw new InvalidParameter(
                    "Ngày trong khoảng không hợp lệ: " + key);
        }
    }

    private static Object coerce(String key,
                                 Map<String, Object> param,
                                 Object raw) {
        if (!(raw instanceof String || raw instanceof Number
                || raw instanceof Boolean)) {
            throw new InvalidParameter(
                    "Tham số báo cáo không hợp lệ: " + key);
        }
        String type = String.valueOf(param.get("type"));
        if (!TYPES.contains(type)) {
            throw new InvalidParameter(
                    "Kiểu tham số báo cáo không hợp lệ: " + key);
        }
        // Same bounds as ReportParameters (the renderer re-bind):
        // an unbounded NUMBER such as 1E+200000000 materialises a
        // hundred-million-digit plain string in the audit
        // fingerprint and the dataset filter value before the
        // renderer ever sees it (QA security 2026-12-25), and an
        // unbounded STRING feeds a megabyte CONTAINS predicate.
        String rawText = String.valueOf(raw).trim();
        if ("IMAGE_REF".equals(type)) {
            // Static logo: inline data URI only (PNG/JPEG/GIF,
            // ~5MB decoded), never a URL/path the renderer would
            // fetch. ReportImageSource re-checks bytes/dimensions.
            if (rawText.length() > 7_000_000
                    || !rawText.matches(
                            "data:image/(png|jpeg|gif);base64,"
                                    + "[A-Za-z0-9+/=\\s]+")) {
                throw new InvalidParameter(
                        "Tham số ảnh không hợp lệ: " + key);
            }
            return rawText;
        }
        if (rawText.length() > 2_000) {
            throw new InvalidParameter(
                    "Giá trị tham số quá dài: " + key);
        }
        try {
            Object coerced = switch (type) {
                case "NUMBER" -> boundedDecimal(key, raw, rawText);
                case "BOOLEAN" -> coerceBoolean(key, raw);
                case "DATE" -> raw instanceof LocalDate date ? date
                        : LocalDate.parse(String.valueOf(raw).trim()
                                .substring(0, 10));
                case "DATETIME" -> raw instanceof LocalDateTime time
                        ? time : LocalDateTime.parse(
                                String.valueOf(raw).trim()
                                        .replace(" ", "T"));
                case "RECORD_REF" -> UUID.fromString(
                        String.valueOf(raw).trim()).toString();
                default -> String.valueOf(raw);
            };
            if ("ENUM".equals(type)) {
                requireOption(key, param, coerced);
            }
            return coerced;
        } catch (InvalidParameter e) {
            throw e;
        } catch (RuntimeException e) {
            throw new InvalidParameter(
                    "Giá trị tham số " + key
                            + " không đúng định dạng " + type);
        }
    }

    /** NUMBER bound: precision 38, scale -20..20, text 50 chars. */
    private static BigDecimal boundedDecimal(String key, Object raw,
                                             String rawText) {
        if (raw instanceof Double d && (d.isNaN() || d.isInfinite())
                || raw instanceof Float f
                        && (f.isNaN() || f.isInfinite())
                || rawText.length() > 50) {
            throw new InvalidParameter(
                    "Giá trị số không hợp lệ: " + key);
        }
        BigDecimal decimal = raw instanceof BigDecimal big
                ? big : new BigDecimal(rawText);
        if (decimal.precision() > 38 || decimal.scale() > 20
                || decimal.scale() < -20) {
            throw new InvalidParameter(
                    "Giá trị số vượt giới hạn: " + key);
        }
        return decimal;
    }

    private static Boolean coerceBoolean(String key, Object raw) {
        if (raw instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(raw).trim();
        if ("true".equalsIgnoreCase(text)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(text)) {
            return Boolean.FALSE;
        }
        throw new InvalidParameter(
                "Giá trị tham số " + key
                        + " không đúng định dạng BOOLEAN");
    }

    private static void requireOption(String key,
                                      Map<String, Object> param,
                                      Object coerced) {
        if (!(param.get("options") instanceof List<?> options)
                || options.isEmpty()) {
            throw new InvalidParameter(
                    "Tham số lựa chọn chưa khai giá trị: " + key);
        }
        for (Object item : options) {
            if (item instanceof Map<?, ?> option
                    && String.valueOf(option.get("value"))
                            .equals(String.valueOf(coerced))) {
                return;
            }
        }
        throw new InvalidParameter(
                "Giá trị tham số " + key
                        + " không thuộc danh sách cho phép");
    }
}
