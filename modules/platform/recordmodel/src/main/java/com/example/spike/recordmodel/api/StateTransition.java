package com.example.spike.recordmodel.api;

import java.util.List;
import java.util.Map;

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
 */
public record StateTransition(String name, List<String> fromStatuses,
                              String toStatus, String guardExpression,
                              Map<String, String> labels) {

    public List<String> safeFromStatuses() {
        return fromStatuses == null ? List.of() : fromStatuses;
    }

    public Map<String, String> safeLabels() {
        return labels == null ? Map.of() : labels;
    }
}
