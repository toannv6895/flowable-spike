package com.example.spike.recordstore.api;

import java.util.List;
import java.util.UUID;

/**
 * Truy vấn đẩy xuống DB: filter AST + sort + trang keyset cursor.
 * Trường/op phải thuộc allowlist của định nghĩa published và hợp
 * kiểu; ngoài allowlist là lỗi nêu trường, không lọc trong bộ nhớ,
 * không quét ngầm. Predicate phân quyền (tenant + loại, GĐ5 hàng/
 * trường) do store biên dịch từ {@link ActorContext} + định nghĩa
 * tại một cổng duy nhất — caller không tự thêm hay bỏ predicate
 * được (cổng E4).
 */
public record RecordQuery(FilterNode filter, List<SortKey> sort,
                          String cursor, int limit, Integer offset) {

    public record SortKey(String field, boolean ascending) {
    }

    public enum FilterOp {
        EQ, NE, LT, LTE, GT, GTE, IN, RANGE, CONTAINS, STARTS_WITH, ENDS_WITH
    }

    public sealed interface FilterNode {

        record And(List<FilterNode> children) implements FilterNode {
        }

        record Or(List<FilterNode> children) implements FilterNode {
        }

        record Not(FilterNode child) implements FilterNode {
        }

        /** Giá trị decimal truyền dạng chuỗi; IN/RANGE nhận List. */
        record Comparison(String field, FilterOp op, Object value)
                implements FilterNode {
        }

        record IsNull(String field, boolean negated) implements FilterNode {
        }

        record ReferenceEq(String field, UUID targetId) implements FilterNode {
        }

        record ChildExists(String childField, FilterNode filter)
                implements FilterNode {
        }
    }
}
