package com.example.spike.recordmodel.api;

import java.util.Map;

/**
 * Một bản ghi dữ liệu cũ đưa vào đếm bẩn P5.1 (cổng E5): {@code ref}
 * là định danh phía nguồn (vd id {@code do_instance}) chỉ để báo cáo
 * chỉ đúng bản ghi, {@code data} là nội dung đã parse giữ nguyên kiểu
 * JSON (số dạng chuỗi vẫn là {@link String}, số JSON là
 * {@link Number}) để phân biệt được lớp bẩn "số dạng chuỗi".
 * {@code businessKey}/{@code externalId} là giá trị cột khoá phía cũ,
 * null nếu loại cũ không khai khoá đó.
 */
public record LegacyInstanceSample(String ref, String businessKey,
                                   String externalId,
                                   Map<String, Object> data) {

    public LegacyInstanceSample {
        data = data == null ? Map.of() : data;
    }
}
