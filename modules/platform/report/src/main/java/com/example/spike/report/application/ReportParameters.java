package com.example.spike.report.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Allowlist tham so bao cao: chi khoa da khai trong definition moi
 * duoc vao renderer, ep kieu theo khai bao, tham so he thong cua
 * Jasper (REPORT_*, IS_IGNORE_PAGINATION...) khong bao gio nhan tu
 * client ke ca khi definition co khai trung ten. Khong putAll.
 */
public final class ReportParameters {

    /** Tham so khong hop le; thong diep an toan cho nguoi dung. */
    public static final class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }

    private static final Pattern KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Pattern RECORD_REF =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");
    private static final Set<String> TYPES = Set.of(
            "STRING", "NUMBER", "BOOLEAN", "DATE", "DATETIME",
            "ENUM", "RECORD_REF", "IMAGE_REF", "DATE_RANGE");
    private static final Set<String> MULTI_TYPES = Set.of(
            "ENUM", "STRING", "NUMBER", "RECORD_REF");
    private static final int MAX_MULTI_VALUES = 100;
    private static final Set<String> SYSTEM_KEYS = Set.of(
            "REPORT_PARAMETERS_MAP", "JASPER_REPORTS_CONTEXT",
            "JASPER_REPORT", "REPORT_CONNECTION", "REPORT_MAX_COUNT",
            "REPORT_DATA_SOURCE", "REPORT_SCRIPTLET", "REPORT_LOCALE",
            "REPORT_RESOURCE_BUNDLE", "REPORT_TIME_ZONE",
            "REPORT_VIRTUALIZER", "REPORT_CLASS_LOADER",
            "REPORT_FORMAT_FACTORY", "IS_IGNORE_PAGINATION",
            "MAX_PAGE_HEIGHT", "MAX_PAGE_WIDTH", "REPORT_TEMPLATES",
            "SORT_FIELDS", "REPORT_CONTEXT", "FILTER",
            "REPOSITORY_CONTEXT", "PAGE_NUMBER", "COLUMN_NUMBER",
            "REPORT_COUNT", "PAGE_COUNT", "COLUMN_COUNT");
    private static final int MAX_PARAMETERS = 50;
    private static final int MAX_STRING = 2_000;

    private ReportParameters() {
    }

    public static boolean isSystemKey(String key) {
        return key != null && (SYSTEM_KEYS.contains(key)
                || key.startsWith("REPORT_"));
    }

    /**
     * Gan tham so client theo khai bao. Khoa la bi tu choi (khong
     * bo qua im lang), thieu required bi tu choi, gia tri ep kieu.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> bind(
            Map<String, Object> definition,
            Map<String, Object> clientParameters) {
        Map<String, Object> client = clientParameters == null
                ? Map.of() : clientParameters;
        List<?> declared = definition.get("parameters") instanceof List<?> list
                ? list : List.of();
        if (declared.size() > MAX_PARAMETERS) {
            throw new Refused("Báo cáo khai quá nhiều tham số");
        }
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Object item : declared) {
            if (!(item instanceof Map<?, ?> raw)) {
                throw new Refused("Khai báo tham số không hợp lệ");
            }
            Map<String, Object> parameter = (Map<String, Object>) raw;
            String key = String.valueOf(parameter.get("key"));
            String type = String.valueOf(parameter.get("type"));
            if (!KEY.matcher(key).matches() || isSystemKey(key)) {
                throw new Refused("Khoá tham số không hợp lệ: " + key);
            }
            if (!TYPES.contains(type)) {
                throw new Refused("Kiểu tham số không hỗ trợ: " + type);
            }
            if (byKey.put(key, parameter) != null) {
                throw new Refused("Khoá tham số bị trùng: " + key);
            }
        }
        for (String key : client.keySet()) {
            if (!byKey.containsKey(key)) {
                throw new Refused("Tham số không thuộc báo cáo: " + key);
            }
        }
        Map<String, Object> bound = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> entry
                : byKey.entrySet()) {
            String key = entry.getKey();
            Map<String, Object> parameter = entry.getValue();
            Object value = client.containsKey(key)
                    ? client.get(key) : parameter.get("defaultValue");
            if (com.example.spike.report.domain
                    .ReportParameterPolicy
                    .isEmptySupplied(value)) {
                // QA MISSING F-02, mirrored from the policy
                // binder: "" means unset,
                // so the renderer re-bind can never refuse a
                // preview the policy accepted (or vice versa).
                value = null;
            }
            if (value == null) {
                if (Boolean.TRUE.equals(parameter.get("required"))) {
                    throw new Refused("Thiếu tham số bắt buộc: " + key);
                }
                continue;
            }
            Object coerced = coerceValue(key, parameter, value);
            if (Boolean.TRUE.equals(parameter.get("required"))
                    && coerced instanceof List<?> list
                    && (list.isEmpty() || list.stream()
                            .allMatch(item -> item == null))) {
                throw new Refused("Thiếu tham số bắt buộc: " + key);
            }
            bound.put(key, coerced);
        }
        validateCascade(byKey, bound);
        return bound;
    }

    /**
     * Multi-select binds a list of coerced scalars, DATE_RANGE a
     * two-element [from, to] list (null = open bound); both keep
     * the same fail-closed rules as ReportParameterPolicy so the
     * renderer re-bind can never widen what the policy accepted.
     */
    private static Object coerceValue(String key,
                                      Map<String, Object> parameter,
                                      Object value) {
        String type = String.valueOf(parameter.get("type"));
        boolean multi = Boolean.TRUE.equals(
                parameter.get("multiValue"));
        if ("DATE_RANGE".equals(type)) {
            if (multi) {
                throw new Refused(
                        "Tham số khoảng ngày không chọn nhiều: "
                                + key);
            }
            try {
                return com.example.spike.report.domain
                        .ReportParameterPolicy.dateRange(key, value);
            } catch (com.example.spike.report.domain
                    .ReportParameterPolicy.InvalidParameter e) {
                throw new Refused(e.getMessage());
            }
        }
        if (!multi) {
            return coerce(key, type, value, parameter);
        }
        if (!MULTI_TYPES.contains(type)) {
            throw new Refused(
                    "Kiểu tham số không chọn nhiều được: " + key);
        }
        if (!(value instanceof List<?> list)) {
            throw new Refused(
                    "Tham số chọn nhiều cần danh sách: " + key);
        }
        if (list.size() > MAX_MULTI_VALUES) {
            throw new Refused("Tham số chọn nhiều quá "
                    + MAX_MULTI_VALUES + " giá trị: " + key);
        }
        List<Object> out = new java.util.ArrayList<>();
        Set<String> seen = new java.util.LinkedHashSet<>();
        for (Object item : list) {
            if (item == null) {
                throw new Refused(
                        "Giá trị tham số không hợp lệ: " + key);
            }
            Object coerced = coerce(key, type, item, parameter);
            if (seen.add(com.example.spike.report.domain
                    .ReportAggregateMath.canonical(coerced))) {
                out.add(coerced);
            }
        }
        return List.copyOf(out);
    }

    /** Cascade re-check at the renderer gate (see policy). */
    private static void validateCascade(
            Map<String, Map<String, Object>> declared,
            Map<String, Object> bound) {
        for (Map.Entry<String, Map<String, Object>> entry
                : declared.entrySet()) {
            String key = entry.getKey();
            Object dependsOn = entry.getValue().get("dependsOn");
            if (dependsOn == null || !bound.containsKey(key)) {
                continue;
            }
            String parentKey = String.valueOf(dependsOn);
            if (!declared.containsKey(parentKey)
                    || parentKey.equals(key)
                    || !bound.containsKey(parentKey)) {
                throw new Refused(
                        "Tham số phụ thuộc không hợp lệ: " + key);
            }
            Set<String> parentValues =
                    new java.util.LinkedHashSet<>();
            Object parent = bound.get(parentKey);
            if (parent instanceof List<?> list) {
                list.forEach(item -> parentValues.add(
                        com.example.spike.report.domain
                                .ReportAggregateMath
                                .canonical(item)));
            } else {
                parentValues.add(com.example.spike.report.domain
                        .ReportAggregateMath.canonical(parent));
            }
            List<Object> childValues = bound.get(key)
                    instanceof List<?> list
                    ? new java.util.ArrayList<>(list)
                    : List.of(bound.get(key));
            Object optionsRaw = entry.getValue().get("options");
            if (!(optionsRaw instanceof List<?> options)
                    || options.isEmpty()) {
                throw new Refused(
                        "Tham số phụ thuộc chưa khai lựa chọn: "
                                + key);
            }
            for (Object child : childValues) {
                boolean allowed = options.stream().anyMatch(item ->
                        item instanceof Map<?, ?> option
                                && com.example.spike.report.domain
                                        .ReportAggregateMath
                                        .canonical(option.get("value"))
                                        .equals(com.example.spike
                                                .report.domain
                                                .ReportAggregateMath
                                                .canonical(child))
                                && option.get("parentValue") != null
                                && parentValues.contains(
                                        com.example.spike.report
                                                .domain
                                                .ReportAggregateMath
                                                .canonical(option.get(
                                                        "parentValue"))));
                if (!allowed) {
                    throw new Refused("Giá trị tham số " + key
                            + " không thuộc lựa chọn của "
                            + parentKey);
                }
            }
        }
    }

    private static Object coerce(String key, String type, Object value,
                                 Map<String, Object> parameter) {
        try {
            return switch (type) {
                case "STRING" -> stringValue(key, value);
                case "IMAGE_REF" -> imageValue(key, value);
                case "RECORD_REF" -> {
                    String text = stringValue(key, value);
                    if (!RECORD_REF.matcher(text).matches()) {
                        throw new Refused(
                                "Tham chiếu bản ghi không hợp lệ: " + key);
                    }
                    yield text;
                }
                case "ENUM" -> {
                    String text = stringValue(key, value);
                    if (parameter.get("options") instanceof List<?> options
                            && !options.isEmpty()
                            && options.stream().noneMatch(option ->
                                    option instanceof Map<?, ?> map
                                            && text.equals(String.valueOf(
                                                    map.get("value"))))) {
                        throw new Refused(
                                "Giá trị tham số ngoài danh sách: " + key);
                    }
                    yield text;
                }
                case "NUMBER" -> decimalValue(key, value);
                case "BOOLEAN" -> booleanValue(key, value);
                case "DATE" -> dateValue(key, value);
                case "DATETIME" -> dateTimeValue(key, value);
                default -> throw new Refused(
                        "Kiểu tham số không hỗ trợ: " + type);
            };
        } catch (Refused refused) {
            throw refused;
        } catch (RuntimeException e) {
            throw new Refused("Giá trị tham số không hợp lệ: " + key);
        }
    }

    static String imageValue(String key, Object value) {
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            throw new Refused("Giá trị tham số không hợp lệ: " + key);
        }
        String text = String.valueOf(value).trim();
        if (text.length() > 7_000_000 || !text.matches(
                "data:image/(png|jpeg|gif);base64,[A-Za-z0-9+/=\\s]+")) {
            throw new Refused("Tham số ảnh không hợp lệ: " + key);
        }
        return text;
    }

    static String stringValue(String key, Object value) {
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            throw new Refused("Giá trị tham số không hợp lệ: " + key);
        }
        String text = String.valueOf(value);
        if (text.length() > MAX_STRING) {
            throw new Refused("Giá trị tham số quá dài: " + key);
        }
        return text;
    }

    static BigDecimal decimalValue(String key, Object value) {
        if (value instanceof Double d
                && (d.isNaN() || d.isInfinite())) {
            throw new Refused("Giá trị số không hợp lệ: " + key);
        }
        if (value instanceof Float f
                && (f.isNaN() || f.isInfinite())) {
            throw new Refused("Giá trị số không hợp lệ: " + key);
        }
        String text = String.valueOf(value).trim();
        if (text.length() > 50) {
            throw new Refused("Giá trị số không hợp lệ: " + key);
        }
        BigDecimal decimal = new BigDecimal(text);
        if (decimal.precision() > 38 || decimal.scale() > 20
                || decimal.scale() < -20) {
            throw new Refused("Giá trị số vượt giới hạn: " + key);
        }
        return decimal;
    }

    static Boolean booleanValue(String key, Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if ("true".equalsIgnoreCase(String.valueOf(value))) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(String.valueOf(value))) {
            return Boolean.FALSE;
        }
        throw new Refused("Giá trị đúng/sai không hợp lệ: " + key);
    }

    static LocalDate dateValue(String key, Object value) {
        return dateValue(key, value,
                com.example.spike.report.domain.ReportMath.DEFAULT_ZONE);
    }

    static LocalDate dateValue(String key, Object value,
            java.time.ZoneId zone) {
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate();
        }
        if (value instanceof java.time.Instant instant) {
            return instant.atZone(zone).toLocalDate();
        }
        String text = String.valueOf(value).trim();
        try {
            return java.time.OffsetDateTime.parse(text)
                    .atZoneSameInstant(zone).toLocalDate();
        } catch (RuntimeException notOffset) {
            // Naive text is wall time in the report zone.
        }
        try {
            return LocalDate.parse(text);
        } catch (RuntimeException e) {
            return LocalDateTime.parse(text).toLocalDate();
        }
    }

    static LocalDateTime dateTimeValue(String key, Object value) {
        return dateTimeValue(key, value,
                com.example.spike.report.domain.ReportMath.DEFAULT_ZONE);
    }

    static LocalDateTime dateTimeValue(String key, Object value,
            java.time.ZoneId zone) {
        if (value instanceof LocalDateTime dateTime) {
            return dateTime;
        }
        if (value instanceof LocalDate date) {
            return date.atStartOfDay();
        }
        if (value instanceof java.time.Instant instant) {
            return LocalDateTime.ofInstant(instant, zone);
        }
        String text = String.valueOf(value).trim();
        try {
            return java.time.OffsetDateTime.parse(text)
                    .atZoneSameInstant(zone).toLocalDateTime();
        } catch (RuntimeException notOffset) {
            // Naive text is wall time in the report zone.
        }
        try {
            return LocalDateTime.parse(text);
        } catch (RuntimeException e) {
            return LocalDate.parse(text).atStartOfDay();
        }
    }
}
