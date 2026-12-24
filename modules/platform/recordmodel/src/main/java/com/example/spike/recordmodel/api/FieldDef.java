package com.example.spike.recordmodel.api;

import java.util.Map;

import com.example.spike.expression.api.ExpressionSource;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Định nghĩa trường đầy đủ của loại bản ghi. {@code typeRef} trỏ vào
 * dictionary (primitive/enum/object/array/contentItem). Trường
 * {@code promoted} không lưu ở đây: suy ra từ {@code aggregatable}/
 * {@code unique} và registry slot khi publish (gd1-design.md §4.3,
 * cổng E1). Tên trường trùng tên hệ thống (id/status/tenantId/...)
 * bị validator cấm.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record FieldDef(String name, String typeRef, FieldKind kind,
                       boolean required, boolean unique, boolean indexed,
                       boolean searchable, boolean aggregatable,
                       ExpressionSource defaultExpression,
                       ExpressionSource computedExpression,
                       String pattern, String minValue, String maxValue,
                       ExpressionSource requiredWhen,
                       ReferenceDef reference, ChildDef child,
                       Map<String, String> labels, Integer order,
                       boolean projectable, boolean sensitive) {

    /** Hành vi khi bản ghi đích của reference bị xoá mềm. */
    public enum OnDeleteBehavior { BLOCK, DETACH, CASCADE_SOFT }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReferenceDef(String targetTypeKey,
                               OnDeleteBehavior onDelete) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChildDef(String childTypeKey, String orderBy) {
    }

    @JsonIgnore
    public FieldKind effectiveKind() {
        return kind == null ? FieldKind.SCALAR : kind;
    }

    /** Hành vi xoá đích hiệu lực: không khai = BLOCK (mặc định an toàn). */
    @JsonIgnore
    public OnDeleteBehavior effectiveOnDelete() {
        return reference == null || reference.onDelete() == null
                ? OnDeleteBehavior.BLOCK : reference.onDelete();
    }

    /**
     * Trường được promotion lên slot cột thật khi publish: aggregatable
     * bắt buộc promotion, unique cũng cấp slot để unique index một phần
     * chạy trên cột thật (gd1-design.md §2, §4.3).
     */
    @JsonIgnore
    public boolean promoted() {
        return aggregatable || unique;
    }

    @JsonIgnore
    public boolean computed() {
        return computedExpression != null
                && computedExpression.source() != null
                && !computedExpression.source().isBlank();
    }

    @JsonIgnore
    public boolean hasDefault() {
        return defaultExpression != null
                && defaultExpression.source() != null
                && !defaultExpression.source().isBlank();
    }

    @JsonIgnore
    public Map<String, String> safeLabels() {
        return labels == null ? Map.of() : labels;
    }
}
