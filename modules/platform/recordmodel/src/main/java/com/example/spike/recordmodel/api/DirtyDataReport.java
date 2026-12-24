package com.example.spike.recordmodel.api;

import java.util.List;
import java.util.Map;

/**
 * Kết quả đếm bẩn dữ liệu cũ theo lớp lỗi (probe P5.1/P5.2, cổng E5):
 * số lượng theo từng lớp + ví dụ có trần để sửa dữ liệu, không ép
 * kiểu im lặng và không dừng ở lỗi đầu tiên. Chi tiết ví dụ không
 * chứa giá trị gốc của trường (trường nhạy cảm không rò qua báo cáo),
 * chỉ nêu kỳ vọng so với kiểu thực nhận.
 */
public record DirtyDataReport(String typeKey, long totalInstances,
                              long dirtyInstances,
                              Map<String, Long> countsByClass,
                              List<Example> examples) {

    public DirtyDataReport {
        countsByClass = countsByClass == null ? Map.of() : Map.copyOf(countsByClass);
        examples = examples == null ? List.of() : List.copyOf(examples);
    }

    /** Một ví dụ bẩn: bản ghi nào, trường nào, lớp lỗi nào. */
    public record Example(String instanceRef, String field,
                          String issueClass, String detail) {
    }

    /** Tên lớp lỗi ổn định của đếm bẩn; đổi tên là đổi hợp đồng báo cáo. */
    public static final class IssueClass {
        public static final String WRONG_TYPE = "WRONG_TYPE";
        public static final String MISSING_REQUIRED = "MISSING_REQUIRED";
        public static final String NUMERIC_AS_STRING = "NUMERIC_AS_STRING";
        public static final String INVALID_DATE = "INVALID_DATE";
        public static final String UNKNOWN_ENUM = "UNKNOWN_ENUM";
        public static final String UNKNOWN_FIELD = "UNKNOWN_FIELD";
        public static final String INVALID_PATTERN = "INVALID_PATTERN";
        public static final String OUT_OF_RANGE = "OUT_OF_RANGE";
        public static final String DUPLICATE_BUSINESS_KEY = "DUPLICATE_BUSINESS_KEY";
        public static final String DUPLICATE_EXTERNAL_ID = "DUPLICATE_EXTERNAL_ID";
        public static final String DUPLICATE_UNIQUE_FIELD = "DUPLICATE_UNIQUE_FIELD";
        public static final String BROKEN_REFERENCE = "BROKEN_REFERENCE";
        public static final String CHILD_DATA_EMBEDDED = "CHILD_DATA_EMBEDDED";

        private IssueClass() {
        }
    }
}
