package com.example.spike.recordstore.api;

/**
 * Thao tác dữ liệu GĐ5 (gd5-design.md §2). Tách riêng từng bề mặt:
 * có {@link #READ} không tự có {@link #EXPORT}/{@link #AGGREGATE}/
 * {@link #SEARCH} — xuất hàng loạt, tổng hợp và tìm qua lớp chiếu là
 * bề mặt rò riêng, grant phải khai tường minh.
 */
public enum Operation {
    READ, CREATE, UPDATE, DELETE, TRANSITION, EXPORT, AGGREGATE, SEARCH
}
