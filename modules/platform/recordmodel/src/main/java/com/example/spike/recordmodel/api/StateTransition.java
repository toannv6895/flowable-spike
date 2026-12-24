package com.example.spike.recordmodel.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * Một cạnh máy trạng thái khai báo trên định nghĩa loại bản ghi
 * (core generic GĐ2, gd2-design.md). {@code fromStatuses} là tập
 * trạng thái nguồn được phép, {@code toStatus} là trạng thái đích;
 * chuyển trạng thái chỉ qua cạnh đã khai, chiếm trạng thái bằng
 * UPDATE có điều kiện (status IN from + row_version) trong cùng
 * giao dịch với hiệu ứng — duyệt hai lần chạm lỗi cạnh, không chạm
 * hiệu ứng. {@code guardExpression} (tuỳ chọn) là biểu thức boolean
 * v2 trên dữ liệu bản ghi hiện tại, đánh giá phía server trước khi
 * chiếm trạng thái; null = không cổng.
 *
 * {@code actionOnly}: cạnh chỉ được chiếm qua bước transition của
 * một hành động khai báo (nơi hiệu ứng kèm theo như biến động/đảo
 * biến động chạy nguyên tử cùng giao dịch); gọi transition trực
 * tiếp bị chặn để không bỏ qua hiệu ứng. Vắng mặt/false = gọi trực
 * tiếp như cũ.
 *
 * <p>{@code callerGroups} (GĐ2 lát executor, ADR-0003): nhóm được
 * gọi cạnh này, giao với sàn {@code allowedGroups} của loại. Rỗng =
 * thừa hưởng sàn loại (tương thích lát 1); có khai = actor phải
 * thuộc một nhóm đó hoặc admin tenant, ngoài ra bị chặn fail-closed.
 */
public record StateTransition(String name, List<String> fromStatuses,
                              String toStatus, String guardExpression,
                              Map<String, String> labels,
                              List<String> callerGroups,
                              Boolean actionOnly) {

    // Jackson phải dùng canonical constructor: constructor tương
    // thích 5-arg bên dưới sẽ làm mất callerGroups khi đọc JSON.
    @JsonCreator
    public StateTransition {
    }

    /** Tương thích lát 1: chưa khai callerGroups cho cạnh. */
    public StateTransition(String name, List<String> fromStatuses,
                           String toStatus, String guardExpression,
                           Map<String, String> labels) {
        this(name, fromStatuses, toStatus, guardExpression, labels,
                List.of(), null);
    }

    /** Tương thích: chưa khai actionOnly cho cạnh. */
    public StateTransition(String name, List<String> fromStatuses,
                           String toStatus, String guardExpression,
                           Map<String, String> labels,
                           List<String> callerGroups) {
        this(name, fromStatuses, toStatus, guardExpression, labels,
                callerGroups, null);
    }

    /** Cạnh chỉ chạy qua hành động khai báo, không gọi trực tiếp. */
    public boolean safeActionOnly() {
        return Boolean.TRUE.equals(actionOnly);
    }

    public boolean actionOnlyFlag() {
        return Boolean.TRUE.equals(actionOnly);
    }

    public List<String> safeFromStatuses() {
        return fromStatuses == null ? List.of() : fromStatuses;
    }

    public List<String> safeCallerGroups() {
        return callerGroups == null ? List.of() : callerGroups;
    }

    public Map<String, String> safeLabels() {
        return labels == null ? Map.of() : labels;
    }
}
