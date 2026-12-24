package com.example.spike.recordmodel.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;

/**
 * Đếm bẩn dữ liệu cũ so với một định nghĩa loại bản ghi (probe
 * P5.1/P5.2, cổng E5). Đây là tính năng báo cáo dùng lại được cho
 * migration khô của lát E, không phải script chạy một lần: cùng một
 * bộ phân tích chạy trên bản sao dữ liệu thật, corpus bẩn tổng hợp
 * và kiểm tra trước publish thêm unique/reference.
 *
 * <p>{@code knownReferenceIds} cho phép kiểm reference hỏng theo tồn
 * tại: khoá là tên trường reference, giá trị là tập id đích hợp lệ
 * phía nguồn; trường không có trong map thì chỉ kiểm định dạng UUID.
 */
public interface DirtyDataAnalyzer {

    DirtyDataReport analyze(RecordTypeDefinition definition,
                            DataDictionaryDefinition dictionary,
                            List<LegacyInstanceSample> samples,
                            Map<String, Set<String>> knownReferenceIds);

    default DirtyDataReport analyze(RecordTypeDefinition definition,
                                    DataDictionaryDefinition dictionary,
                                    List<LegacyInstanceSample> samples) {
        return analyze(definition, dictionary, samples, Map.of());
    }
}
