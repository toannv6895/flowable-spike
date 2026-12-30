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
            "ENUM", "RECORD_REF", "IMAGE_REF");

    public static final Set<String> FILTER_OPS = Set.of(
            "EQ", "NE", "LT", "LTE", "GT", "GTE",
            "CONTAINS", "STARTS_WITH");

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
        List<FilterBinding> filters = new ArrayList<>();
        List<String> masked = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> entry
                : declared.entrySet()) {
            String key = entry.getKey();
            Map<String, Object> param = entry.getValue();
            Object raw = given.containsKey(key) ? given.get(key)
                    : param.get("defaultValue");
            if (raw == null) {
                // K-04: allowNull is the explicit escape from
                // required; without it a missing required value
                // still fails closed.
                if (Boolean.TRUE.equals(param.get("required"))
                        && !Boolean.TRUE.equals(
                                param.get("allowNull"))) {
                    throw new InvalidParameter(
                            "Thiếu tham số bắt buộc: " + key);
                }
                continue;
            }
            if ("".equals(raw)) {
                // R10Q-01 blank semantics, one rule everywhere
                // (policy, renderer re-bind, designer): blank is
                // a value only for STRING/ENUM and bypasses the
                // available-options closed set when allowBlank
                // (or the parameter is optional); for typed
                // parameters blank binds as absent. Required
                // without allowBlank still fails closed.
                if (Boolean.TRUE.equals(param.get("required"))
                        && !Boolean.TRUE.equals(
                                param.get("allowBlank"))) {
                    throw new InvalidParameter(
                            "Thiếu tham số bắt buộc: " + key);
                }
                String blankType = String.valueOf(
                        param.get("type"));
                if (!"STRING".equals(blankType)
                        && !"ENUM".equals(blankType)) {
                    // Explicit null keeps the blank marker for
                    // the renderer re-bind; absent would read
                    // as missing-required there.
                    values.put(key, null);
                    masked.add(key + "=" + (Boolean.TRUE.equals(
                            param.get("sensitive"))
                            ? "***" : "blank"));
                    continue;
                }
            }
            Object coerced = coerce(key, param, raw);
            values.put(key, coerced);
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
                filters.add(new FilterBinding(field, op,
                        queryValue(coerced)));
            }
        }
        return new Bound(values, List.copyOf(filters),
                String.join(",", masked));
    }

    /**
     * True when a declared default value matches its declared
     * type (R7QA2-01): the definition validator uses this so a
     * NUMBER parameter defaulting to "abc-sai" is refused at
     * save/validate time, not only when a render binds it. An
     * empty string is a value only for STRING/ENUM; for typed
     * parameters it is invalid, mirroring the designer check.
     * Never throws and never echoes the raw value.
     */
    public static boolean validDeclaredValue(
            Map<String, Object> param, Object value) {
        if (value == null) {
            return true;
        }
        String type = String.valueOf(param.get("type"));
        if ("".equals(value)
                && !"STRING".equals(type)
                && !"ENUM".equals(type)) {
            // R10Q-01: a blank typed default is "no default"
            // when blank is allowed or the parameter optional.
            return Boolean.TRUE.equals(param.get("allowBlank"))
                    || !Boolean.TRUE.equals(
                            param.get("required"));
        }
        try {
            coerce(String.valueOf(param.get("key")), param, value);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Query comparison value: decimals/dates as exact strings. */
    private static Object queryValue(Object coerced) {
        if (coerced instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (coerced instanceof LocalDate
                || coerced instanceof LocalDateTime) {
            return coerced.toString();
        }
        return coerced;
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
            // K-04 available values: a declared options list is
            // the closed value set for every type, not only
            // ENUM (which additionally requires the list).
            boolean blankBypassesOptions = "".equals(coerced)
                    && (Boolean.TRUE.equals(
                            param.get("allowBlank"))
                        || !Boolean.TRUE.equals(
                                param.get("required")));
            if (!blankBypassesOptions
                    && ("ENUM".equals(type)
                        || (param.get("options")
                                instanceof List<?> opts
                            && !opts.isEmpty()))) {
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
