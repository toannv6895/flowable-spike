package com.example.spike.recordstore.api;

import java.util.List;

/** Một trang kết quả; {@code totalCount} đếm cùng vị từ + predicate. */
public record RecordPage(List<RecordView> items, String nextCursor,
                         long totalCount) {
}
