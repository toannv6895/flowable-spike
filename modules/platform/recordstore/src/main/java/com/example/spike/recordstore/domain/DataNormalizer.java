package com.example.spike.recordstore.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Chuẩn hoá + validate dữ liệu ghi theo định nghĩa, trước khi chạm
 * DB. Quy tắc đóng băng GĐ1:
 *
 * <ul>
 *   <li>Decimal/integer truyền <b>dạng chuỗi</b> (API mới) hoặc
 *   {@link BigDecimal} từ caller nội bộ; {@code Double}/{@code Float}
 *   và mọi {@link Number} JSON khác bị từ chối — số đã qua float là
 *   số đã mất chính xác, không âm thầm tính tiếp (cổng E2 P2.3).</li>
 *   <li>Trường computed: giá trị client gửi bị bỏ qua, server tính
 *   lại; trường childCollection/relation không nằm trong data.</li>
 *   <li>Trường lạ, trường hệ thống, sửa {@code status} qua CRUD:
 *   từ chối rõ, không bỏ qua im lặng.</li>
 *   <li>Giá trị chuẩn hoá lưu JSONB: số = chuỗi thập phân nguyên
 *   văn (giữ scale), ngày = ISO date, datetime = ISO offset,
 *   boolean = boolean JSON, reference = chuỗi UUID.</li>
 * </ul>
 */
public final class DataNormalizer {

    /** Trần kích thước data một bản ghi (gd1-design §3.2). */
    public static final int MAX_DATA_BYTES = 256 * 1024;

    private DataNormalizer() {
    }

    /**
     * Validate dữ liệu ghi đầy đủ (create/update đều là ảnh đầy đủ
     * của bản ghi; update không phải patch). {@code computedValues}
     * là giá trị server đã tính cho trường computed (có thể rỗng khi
     * định nghĩa không có computed); trường computed thiếu trong map
     * này mà định nghĩa khai computed thì lỗi ở tầng gọi, không ở đây.
     */
    public static Map<String, Object> normalize(DefinitionSnapshot def,
                                                Map<String, Object> raw,
                                                Map<String, Object> computedValues) {
        Map<String, Object> input = raw == null ? Map.of() : raw;
        if (def.fields().isEmpty()) {
            // Định nghĩa chuyển đổi không có trường nào (thiếu
            // dictionary, lát E): dữ liệu đi qua nguyên trạng trừ
            // trường hệ thống. Định nghĩa có trường thì allowlist
            // chặt như dưới.
            Map<String, Object> passthrough = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : input.entrySet()) {
                if (entry.getKey().equals("status")) {
                    throw new RecordStoreException(
                            ErrorCodes.STATUS_READ_ONLY,
                            "Trường status là cột hệ thống, không sửa qua CRUD");
                }
                if (DefinitionSnapshot.SYSTEM_FIELDS.contains(entry.getKey())) {
                    throw validation("Trường " + entry.getKey()
                            + " là trường hệ thống, không ghi qua data");
                }
                if (entry.getValue() != null) {
                    passthrough.put(entry.getKey(), entry.getValue());
                }
            }
            return passthrough;
        }
        Map<String, FieldDef> fields = def.fieldMap();
        for (String key : input.keySet()) {
            if (key.equals("status")) {
                throw new RecordStoreException(ErrorCodes.STATUS_READ_ONLY,
                        "Trường status là cột hệ thống, không sửa qua CRUD");
            }
            if (DefinitionSnapshot.SYSTEM_FIELDS.contains(key)) {
                throw validation("Trường " + key
                        + " là trường hệ thống, không ghi qua data");
            }
            if (!fields.containsKey(key)) {
                throw validation("Trường " + key
                        + " không có trong định nghĩa loại " + def.typeKey());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (FieldDef field : def.fields()) {
            if (field.effectiveKind() == FieldKind.CHILD_COLLECTION
                    || field.effectiveKind() == FieldKind.RELATION) {
                if (input.containsKey(field.name())
                        && input.get(field.name()) != null) {
                    throw validation("Trường " + field.name()
                            + " là quan hệ, ghi qua endpoint quan hệ/dòng con");
                }
                continue;
            }
            Object value;
            if (field.computedExpression() != null
                    || field.hasMovement() || field.hasRollup()) {
                // Client gửi gì cũng không vào: computed do server
                // tính, gương movement/rollup do engine GĐ3 duy trì
                // (caller đưa giá trị hệ thống qua computedValues;
                // việc từ chối 400 khi client gửi khác giá trị hiện
                // tại nằm ở store, nơi biết giá trị hiện tại).
                value = computedValues == null ? null
                        : computedValues.get(field.name());
            } else {
                value = input.get(field.name());
            }
            Object normalized = normalizeValue(field, value);
            if (normalized == null) {
                if (field.required()) {
                    throw validation("Trường " + field.name() + " là bắt buộc");
                }
                continue;
            }
            checkConstraints(field, normalized);
            out.put(field.name(), normalized);
        }
        return out;
    }

    /** Chuẩn hoá một giá trị theo kiểu trường; null vào, null ra. */
    public static Object normalizeValue(FieldDef field, Object value) {
        if (value == null) {
            return null;
        }
        return switch (FieldTypes.storageKind(field)) {
            case TEXT -> normalizeText(field, value);
            case NUMERIC -> normalizeNumeric(field, value);
            case BOOLEAN -> normalizeBoolean(field, value);
            case DATE -> normalizeDate(field, value);
            case TIMESTAMP -> normalizeTimestamp(field, value);
            case OTHER -> value;
        };
    }

    private static Object normalizeText(FieldDef field, Object value) {
        if (!(value instanceof String text)) {
            throw validation("Trường " + field.name()
                    + ": cần chuỗi, nhận " + typeName(value));
        }
        if (field.effectiveKind() == FieldKind.REFERENCE) {
            try {
                return UUID.fromString(text.trim()).toString();
            } catch (IllegalArgumentException e) {
                throw validation("Trường " + field.name()
                        + ": cần mã bản ghi đích dạng UUID");
            }
        }
        return text;
    }

    private static Object normalizeNumeric(FieldDef field, Object value) {
        BigDecimal number;
        if (value instanceof BigDecimal decimal) {
            number = decimal;
        } else if (value instanceof String text) {
            try {
                number = new BigDecimal(text.trim());
            } catch (NumberFormatException e) {
                throw validation("Trường " + field.name()
                        + ": cần số dạng chuỗi thập phân, nhận chuỗi không phải số");
            }
            // Giữ nguyên văn chuỗi (scale) sau khi đã chứng minh là số.
            if (FieldTypes.isIntegral(field)
                    && number.stripTrailingZeros().scale() > 0) {
                throw validation("Trường " + field.name()
                        + ": cần số nguyên, nhận " + text.trim());
            }
            return text.trim();
        } else if (value instanceof Number) {
            throw validation("Trường " + field.name()
                    + ": số phải truyền dạng chuỗi thập phân để giữ chính xác, "
                    + "không truyền dạng number");
        } else {
            throw validation("Trường " + field.name()
                    + ": cần số dạng chuỗi thập phân, nhận " + typeName(value));
        }
        if (FieldTypes.isIntegral(field)
                && number.stripTrailingZeros().scale() > 0) {
            throw validation("Trường " + field.name() + ": cần số nguyên");
        }
        return number.toPlainString();
    }

    private static Object normalizeBoolean(FieldDef field, Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text
                && (text.equalsIgnoreCase("true")
                || text.equalsIgnoreCase("false"))) {
            return Boolean.valueOf(text);
        }
        throw validation("Trường " + field.name()
                + ": cần true/false, nhận " + typeName(value));
    }

    private static Object normalizeDate(FieldDef field, Object value) {
        if (value instanceof LocalDate date) {
            return date.toString();
        }
        if (value instanceof String text) {
            try {
                return LocalDate.parse(text.trim()).toString();
            } catch (DateTimeParseException e) {
                throw validation("Trường " + field.name()
                        + ": cần ngày ISO yyyy-MM-dd");
            }
        }
        throw validation("Trường " + field.name()
                + ": cần ngày ISO yyyy-MM-dd, nhận " + typeName(value));
    }

    private static Object normalizeTimestamp(FieldDef field, Object value) {
        if (value instanceof Instant instant) {
            return instant.toString();
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.toString();
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            try {
                return OffsetDateTime.parse(trimmed).toString();
            } catch (DateTimeParseException ignored) {
                try {
                    return Instant.parse(trimmed).toString();
                } catch (DateTimeParseException e) {
                    throw validation("Trường " + field.name()
                            + ": cần datetime ISO có múi giờ");
                }
            }
        }
        throw validation("Trường " + field.name()
                + ": cần datetime ISO có múi giờ, nhận " + typeName(value));
    }

    private static void checkConstraints(FieldDef field, Object value) {
        if (field.pattern() != null && value instanceof String text) {
            if (!Pattern.compile(field.pattern()).matcher(text).matches()) {
                throw validation("Trường " + field.name()
                        + " không khớp mẫu quy định");
            }
        }
        if (FieldTypes.storageKind(field) == FieldTypes.StorageKind.NUMERIC) {
            BigDecimal number = new BigDecimal((String) value);
            if (field.minValue() != null
                    && number.compareTo(new BigDecimal(field.minValue())) < 0) {
                throw validation("Trường " + field.name()
                        + " phải lớn hơn hoặc bằng " + field.minValue());
            }
            if (field.maxValue() != null
                    && number.compareTo(new BigDecimal(field.maxValue())) > 0) {
                throw validation("Trường " + field.name()
                        + " phải nhỏ hơn hoặc bằng " + field.maxValue());
            }
        }
    }

    /** Giá trị bind cho cột slot promotion từ giá trị đã chuẩn hoá. */
    public static Object slotValue(FieldDef field, Object normalized) {
        if (normalized == null) {
            return null;
        }
        return switch (FieldTypes.storageKind(field)) {
            case NUMERIC -> new BigDecimal((String) normalized);
            case TIMESTAMP -> OffsetDateTime.parse(
                    normalizeTimestamp(field, normalized).toString());
            case BOOLEAN -> normalized;
            case DATE -> java.time.LocalDate.parse(normalized.toString())
                    .atStartOfDay(java.time.ZoneOffset.UTC)
                    .toOffsetDateTime();
            case TEXT -> normalized.toString();
            case OTHER -> null;
        };
    }

    private static String typeName(Object value) {
        if (value instanceof Number) {
            return "number";
        }
        if (value instanceof Boolean) {
            return "boolean";
        }
        if (value instanceof Map) {
            return "object";
        }
        if (value instanceof Iterable) {
            return "array";
        }
        return value.getClass().getSimpleName();
    }

    public static RecordStoreException validation(String message) {
        return new RecordStoreException(ErrorCodes.VALIDATION_FAILED, message);
    }
}
