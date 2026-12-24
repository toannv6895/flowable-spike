package com.example.spike.recordmodel.domain;

import static com.example.spike.recordmodel.application.RecordModelTestFixtures.definition;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.dictionary;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordmodel.api.DirtyDataReport;
import com.example.spike.recordmodel.application.LegacyDirtyDataAnalyzer;
import com.example.spike.recordmodel.api.LegacyInstanceSample;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import org.junit.jupiter.api.Test;

/**
 * Corpus bẩn tổng hợp hạt giống cố định (P5.2): mọi lớp lỗi E5 xuất
 * hiện đúng số lần đã gieo, không ép kiểu im lặng.
 */
class LegacyDirtyDataAnalyzerTest {

    private final LegacyDirtyDataAnalyzer analyzer = new LegacyDirtyDataAnalyzer();

    private RecordTypeDefinition orderType() {
        return definition("order",
                field("code", "string").required().unique().pattern("^SO-\\d+$").build(),
                field("total", "decimal").required().min("0").build(),
                field("qty", "integer").build(),
                field("dueDate", "date").build(),
                field("state", "Status").build(),
                field("customer", null).reference("customer").build(),
                field("lines", null).child("order-line", null).build(),
                field("address", "Address").build());
    }

    @Test
    void countsEveryDirtyClass() {
        String knownCustomer = "11111111-1111-4111-8111-111111111111";
        List<LegacyInstanceSample> samples = List.of(
                // Sạch.
                new LegacyInstanceSample("1", "SO-1", "ext-1", Map.of(
                        "code", "SO-1", "total", new BigDecimal("10.50"),
                        "qty", 2, "dueDate", "2026-12-23", "state", "NEW",
                        "customer", knownCustomer,
                        "address", Map.of("city", "Hà Nội"))),
                // Số dạng chuỗi + enum lạ + ngày sai + trường lạ + pattern sai.
                new LegacyInstanceSample("2", "SO-2", "ext-2", Map.of(
                        "code", "XX", "total", "99.5", "dueDate", "23/12/2026",
                        "state", "UNKNOWN", "legacyField", "x")),
                // Thiếu bắt buộc + sai kiểu + reference hỏng + dòng con lồng.
                new LegacyInstanceSample("3", "SO-2", "ext-3", Map.of(
                        "code", "SO-9",
                        "qty", "nhiều", "customer", "not-a-uuid",
                        "lines", List.of(Map.of("amount", 5)))),
                // Trùng code/business_key/external_id với mẫu 1 + ngoài khoảng
                // + reference không tồn tại + object thiếu trường bắt buộc.
                new LegacyInstanceSample("4", "SO-4", "ext-2", Map.of(
                        "code", "SO-9", "total", new BigDecimal("-1"),
                        "customer", "22222222-2222-4222-8222-222222222222",
                        "address", Map.of("zip", "100000"))));
        DirtyDataReport report = analyzer.analyze(orderType(), dictionary(),
                samples, Map.of("customer", Set.of(knownCustomer)));

        assertEquals(4, report.totalInstances());
        assertEquals(3, report.dirtyInstances());
        Map<String, Long> counts = report.countsByClass();
        assertEquals(1L, counts.get(DirtyDataReport.IssueClass.NUMERIC_AS_STRING).longValue());
        assertEquals(1L, counts.get(DirtyDataReport.IssueClass.UNKNOWN_ENUM).longValue());
        assertEquals(1L, counts.get(DirtyDataReport.IssueClass.INVALID_DATE).longValue());
        assertEquals(1L, counts.get(DirtyDataReport.IssueClass.UNKNOWN_FIELD).longValue());
        assertEquals(1L, counts.get(DirtyDataReport.IssueClass.INVALID_PATTERN).longValue());
        // Mẫu 3 thiếu total; mẫu 4 address thiếu city.
        assertEquals(2L, counts.get(DirtyDataReport.IssueClass.MISSING_REQUIRED).longValue());
        assertEquals(1L, counts.get(DirtyDataReport.IssueClass.WRONG_TYPE).longValue());
        assertEquals(2L, counts.get(DirtyDataReport.IssueClass.BROKEN_REFERENCE).longValue());
        assertEquals(1L, counts.get(DirtyDataReport.IssueClass.CHILD_DATA_EMBEDDED).longValue());
        assertEquals(1L, counts.get(DirtyDataReport.IssueClass.OUT_OF_RANGE).longValue());
        // Trùng tính cho mọi bản ghi trong nhóm trùng.
        assertEquals(2L, counts.get(DirtyDataReport.IssueClass.DUPLICATE_BUSINESS_KEY).longValue());
        assertEquals(2L, counts.get(DirtyDataReport.IssueClass.DUPLICATE_EXTERNAL_ID).longValue());
        assertEquals(2L, counts.get(DirtyDataReport.IssueClass.DUPLICATE_UNIQUE_FIELD).longValue());
        assertTrue(report.examples().stream()
                .noneMatch(example -> example.detail().contains("99.5")));
    }

    @Test
    void cleanSamplesReportZero() {
        DirtyDataReport report = analyzer.analyze(orderType(), dictionary(),
                List.of(new LegacyInstanceSample("1", "SO-1", null, Map.of(
                        "code", "SO-1", "total", "10"))));
        // total dạng chuỗi vẫn là bẩn theo lớp riêng, không tự ép kiểu.
        assertEquals(1, report.dirtyInstances());
        assertEquals(1L, report.countsByClass()
                .get(DirtyDataReport.IssueClass.NUMERIC_AS_STRING).longValue());
    }
}
