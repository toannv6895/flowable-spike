package com.example.spike.recordstore.domain;

import java.util.Locale;
import java.util.Set;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;

/**
 * Phân loại kiểu lưu trữ của một trường từ {@code typeRef} của
 * dictionary. Recordstore không import datadictionary: typeRef là
 * chuỗi mờ, phân loại ở đây là hợp đồng duy nhất giữa định nghĩa
 * (recordmodel) và đường lưu/truy vấn. Kiểu không nhận diện được là
 * {@link StorageKind#OTHER}: lưu nguyên trong JSONB, không lọc/sắp/
 * promotion — fail-closed thay vì đoán kiểu.
 */
public final class FieldTypes {

    public enum StorageKind { TEXT, NUMERIC, BOOLEAN, DATE, TIMESTAMP, OTHER }

    private static final Set<String> TEXT_REFS = Set.of(
            "string", "text", "enum", "uuid", "reference");
    private static final Set<String> NUMERIC_REFS = Set.of(
            "integer", "long", "decimal", "double", "float", "number",
            "money", "quantity");
    private static final Set<String> TIMESTAMP_REFS = Set.of(
            "datetime", "timestamp", "instant", "date-time");

    /** Trần slot promotion mỗi loại (gd1-design §4.3). */
    public static final int MAX_TEXT_SLOTS = 4;
    public static final int MAX_NUM_SLOTS = 4;
    public static final int MAX_TS_SLOTS = 2;
    public static final int MAX_BOOL_SLOTS = 2;

    private FieldTypes() {
    }

    public static StorageKind storageKind(FieldDef field) {
        if (field.effectiveKind() == FieldKind.REFERENCE) {
            return StorageKind.TEXT;
        }
        if (field.effectiveKind() != FieldKind.SCALAR) {
            return StorageKind.OTHER;
        }
        String ref = field.typeRef() == null ? ""
                : field.typeRef().trim().toLowerCase(Locale.ROOT);
        if (TEXT_REFS.contains(ref)) {
            return StorageKind.TEXT;
        }
        if (NUMERIC_REFS.contains(ref)) {
            return StorageKind.NUMERIC;
        }
        if (ref.equals("boolean") || ref.equals("bool")) {
            return StorageKind.BOOLEAN;
        }
        if (ref.equals("date")) {
            return StorageKind.DATE;
        }
        if (TIMESTAMP_REFS.contains(ref)) {
            return StorageKind.TIMESTAMP;
        }
        // typeRef là tên kiểu trong dictionary (enum/object/array):
        // recordstore không đọc dictionary nên không phân biệt được.
        // Người thiết kế đã khai indexed/searchable/aggregatable/
        // unique thì trường là vô hướng dùng được như text (enum);
        // không khai gì thì OTHER: lưu nguyên, không lọc/promotion.
        if (field.aggregatable() || field.unique() || field.indexed()
                || field.searchable()) {
            return StorageKind.TEXT;
        }
        return StorageKind.OTHER;
    }

    public static boolean isIntegral(FieldDef field) {
        String ref = field.typeRef() == null ? ""
                : field.typeRef().trim().toLowerCase(Locale.ROOT);
        return ref.equals("integer") || ref.equals("long");
    }

    /**
     * Trường được promotion vào slot cột thật: {@code aggregatable}
     * bắt buộc promotion (kết luận C2 GĐ0), {@code unique} promotion
     * để unique index + kiểm trùng đi đường cột. {@code indexed} đơn
     * thuần đi chỉ mục biểu thức safe-cast, không chiếm slot.
     */
    public static boolean isPromoted(FieldDef field) {
        return (field.aggregatable() || field.unique()
                || field.hasMovement() || field.hasRollup())
                && storageKind(field) != StorageKind.OTHER
                && field.effectiveKind() != FieldKind.CHILD_COLLECTION
                && field.effectiveKind() != FieldKind.RELATION;
    }

    /**
     * Ứng viên auto-promotion (cổng E6 gate2): trường indexed kiểu
     * TEXT (chuỗi/enum/reference) được cấp slot nếu còn trần, thay
     * chỉ mục biểu thức. Lý do đo thật trên PostgreSQL 17: chỉ mục
     * biểu thức JSONB không đi index-only scan được (biến {@code data}
     * trong vị từ/groupBy không nằm trong chỉ mục) và selectivity
     * biểu thức bị planner ước thấp ~60 lần, nên count/aggregate/
     * composite trên trường biểu thức quét heap từng dòng (aggregate
     * 1M: 1.248 ms so vật lý 117 ms). Slot cột thật có stats cột +
     * index-only. Hết slot thì quay về chỉ mục biểu thức, không lỗi;
     * aggregatable/unique vẫn bắt buộc promotion và được cấp trước.
     */
    public static boolean isAutoPromotedCandidate(FieldDef field) {
        return field.indexed() && !isPromoted(field)
                && storageKind(field) == StorageKind.TEXT
                && field.effectiveKind() != FieldKind.CHILD_COLLECTION
                && field.effectiveKind() != FieldKind.RELATION;
    }

    /** Tên cột slot thứ {@code index} (1-based) cho một kiểu lưu trữ. */
    public static String slotColumn(StorageKind kind, int index) {
        return switch (kind) {
            case TEXT -> "prom_text_" + index;
            case NUMERIC -> "prom_num_" + index;
            case TIMESTAMP, DATE -> "prom_ts_" + index;
            case BOOLEAN -> "prom_bool_" + index;
            case OTHER -> throw new IllegalArgumentException(
                    "Trường OTHER không có slot promotion");
        };
    }

    public static int slotCapacity(StorageKind kind) {
        return switch (kind) {
            case TEXT -> MAX_TEXT_SLOTS;
            case NUMERIC -> MAX_NUM_SLOTS;
            case TIMESTAMP, DATE -> MAX_TS_SLOTS;
            case BOOLEAN -> MAX_BOOL_SLOTS;
            case OTHER -> 0;
        };
    }

    /** Hàm safe-cast IMMUTABLE của V32 cho đường biểu thức JSONB. */
    public static String safeCastFunction(StorageKind kind) {
        return switch (kind) {
            case NUMERIC -> "safe_numeric";
            case TIMESTAMP -> "safe_timestamptz";
            case DATE -> "safe_date";
            case BOOLEAN -> "safe_boolean";
            case TEXT, OTHER -> null;
        };
    }

    /** Kiểu SQL của giá trị trường khi so sánh qua đường JSONB. */
    public static String sqlType(StorageKind kind) {
        return switch (kind) {
            case NUMERIC -> "numeric";
            case TIMESTAMP -> "timestamptz";
            case DATE -> "date";
            case BOOLEAN -> "boolean";
            case TEXT, OTHER -> "text";
        };
    }
}
