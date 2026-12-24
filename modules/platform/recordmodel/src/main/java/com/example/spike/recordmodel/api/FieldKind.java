package com.example.spike.recordmodel.api;

/** Loại trường của một loại bản ghi (gd1-design.md §2). */
public enum FieldKind {
    /** Giá trị vô hướng theo typeRef trong dictionary. */
    SCALAR,
    /** Tham chiếu đơn trị tới bản ghi loại khác, lưu UUID trong data. */
    REFERENCE,
    /** Tập dòng con: bản ghi riêng có parent_id, không lồng mảng JSONB. */
    CHILD_COLLECTION,
    /** Quan hệ n-n / cần truy vấn ngược, lưu ở record_relation. */
    RELATION
}
