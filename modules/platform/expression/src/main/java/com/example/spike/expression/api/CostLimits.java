package com.example.spike.expression.api;

/**
 * Trần chi phí xác định của một biểu thức (governor). Vượt trần là
 * lỗi rõ với error code, không tính một phần.
 */
public record CostLimits(int maxLength, int maxDepth, int maxNodes,
                         int maxAggregateElements) {

    /** Trần kế thừa hiện tại + trần tổng hợp GĐ0 (gd0-expression §1). */
    public static final CostLimits DEFAULT =
            new CostLimits(1000, 32, 256, 10_000);
}
