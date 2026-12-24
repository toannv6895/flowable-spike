package com.example.spike.recordmodel.api;

import java.util.Map;

import com.example.spike.expression.api.ExpressionSource;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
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
                       boolean projectable, boolean sensitive,
                       MovementDef movement, RollupDef rollup) {

    /**
     * Creator Jackson duy nhất (static factory để không mơ hồ với
     * canonical constructor): JSON thưa thuộc tính boolean nhận
     * mặc định false thay vì Jackson chọn constructor tương thích
     * 20-arg và đánh rơi movement/rollup (blocker GĐ6).
     */
    @JsonCreator
    public static FieldDef fromJson(
            @JsonProperty("name") String name,
            @JsonProperty("typeRef") String typeRef,
            @JsonProperty("kind") FieldKind kind,
            @JsonProperty("required") Boolean required,
            @JsonProperty("unique") Boolean unique,
            @JsonProperty("indexed") Boolean indexed,
            @JsonProperty("searchable") Boolean searchable,
            @JsonProperty("aggregatable") Boolean aggregatable,
            @JsonProperty("defaultExpression")
            ExpressionSource defaultExpression,
            @JsonProperty("computedExpression")
            ExpressionSource computedExpression,
            @JsonProperty("pattern") String pattern,
            @JsonProperty("minValue") String minValue,
            @JsonProperty("maxValue") String maxValue,
            @JsonProperty("requiredWhen") ExpressionSource requiredWhen,
            @JsonProperty("reference") ReferenceDef reference,
            @JsonProperty("child") ChildDef child,
            @JsonProperty("labels") java.util.Map<String, String> labels,
            @JsonProperty("order") Integer order,
            @JsonProperty("projectable") Boolean projectable,
            @JsonProperty("sensitive") Boolean sensitive,
            @JsonProperty("movement") MovementDef movement,
            @JsonProperty("rollup") RollupDef rollup) {
        return new FieldDef(name, typeRef, kind,
                Boolean.TRUE.equals(required),
                Boolean.TRUE.equals(unique), Boolean.TRUE.equals(indexed),
                Boolean.TRUE.equals(searchable),
                Boolean.TRUE.equals(aggregatable), defaultExpression,
                computedExpression, pattern, minValue, maxValue,
                requiredWhen, reference, child, labels, order,
                Boolean.TRUE.equals(projectable),
                Boolean.TRUE.equals(sensitive), movement, rollup);
    }

    /**
     * Trường biến động chỉ-ghi-thêm (GĐ3): nguồn sự thật duy nhất là
     * tổng các dòng {@code record_movement}; giá trị trong data là
     * gương vật chất hoá, chỉ-đọc với ghi thường. {@code minBalance}/
     * {@code maxBalance} là biên cứng (CHECK DB, không override);
     * {@code guard} là biểu thức boolean thấy
     * {@code $balanceBefore/$balanceAfter/$delta} + trường scalar
     * của chính đích ({@code $target.*}/{@code $record.*}); traversal
     * qua reference, tổng hợp tập con và {@code $input} bị validator
     * cấm tại publish (ngoài tập tiền-khoá). Chỉ vượt được khi khai
     * {@code allowGuardOverride} (khoá nhóm) kèm lý do.
     * {@code reversalGuard}: {@code enforce} (mặc định) hoặc
     * {@code enforceWithOverride}.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MovementDef(Integer scale, String minBalance,
                              String maxBalance, String guard,
                              String guardMessage,
                              String allowGuardOverride,
                              String reversalGuard) {
        @JsonIgnore
        public int effectiveScale() {
            return scale == null ? -1 : scale;
        }

        @JsonIgnore
        public boolean overrideOnReversal() {
            return "enforceWithOverride".equals(reversalGuard);
        }
    }

    /**
     * Trường rollup một cấp (GĐ3): hệ thống duy trì tăng dần trong
     * giao dịch ghi bản ghi nguồn. {@code sourceKind}:
     * {@code inverseReference} (nguồn có reference
     * {@code referenceField} trỏ về cha), {@code childCollection}
     * (nguồn là dòng con, {@code childField} là tập con của cha),
     * {@code relation} (nguồn là đích của quan hệ
     * {@code relationKey} của cha). {@code function}:
     * count|sum|avg|min|max; {@code sourceField} bỏ trống với count.
     * {@code filter} là biểu thức boolean trên bản ghi nguồn
     * ({@code $source.*}), không thấy trường cha, không {@code $now}.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RollupDef(String sourceKind, String sourceTypeKey,
                            String referenceField, String childField,
                            String relationKey, String function,
                            String sourceField, String filter,
                            Integer scale) {
        @JsonIgnore
        public String effectiveFunction() {
            return function == null ? "" : function.trim().toLowerCase();
        }

        @JsonIgnore
        public int effectiveScale() {
            return scale == null ? 10 : scale;
        }
    }

    // Không đặt tên isMovement/isRollup: Jackson suy property
    // "movement"/"rollup" từ getter is* và @JsonIgnore ở đó làm
    // mất cả trường movement/rollup khi đọc/ghi JSON (blocker GĐ6).
    @JsonIgnore
    public boolean hasMovement() {
        return movement != null;
    }

    @JsonIgnore
    public boolean hasRollup() {
        return rollup != null;
    }

    /** Trường do hệ thống duy trì: ghi thường không sửa trực tiếp. */
    @JsonIgnore
    public boolean systemMaintained() {
        return computed() || hasMovement() || hasRollup();
    }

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
        // Gương movement/rollup tự cấp slot số để lọc/sắp theo số dư
        // đi đường cột thật; tính vào trần slot của loại (D3-2).
        return aggregatable || unique || hasMovement() || hasRollup();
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
