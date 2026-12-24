package com.example.spike.recordmodel.domain;

import static com.example.spike.recordmodel.application.RecordModelTestFixtures.definition;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.dictionary;
import static com.example.spike.recordmodel.application.RecordModelTestFixtures.field;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.recordmodel.api.DirtyDataReport;
import com.example.spike.recordmodel.api.LegacyInstanceSample;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.application.LegacyDirtyDataAnalyzer;
import org.junit.jupiter.api.Test;

/**
 * Gate3 P5.1 fixture tổng hợp quy mô: 100.000 bản ghi bẩn gieo xác
 * định theo khối 100 (manifest biết trước từng lớp), phân tích theo
 * lô 10.000 như trần dirty-check HTTP. Đối chiếu đúng từng lớp và số
 * bản ghi bẩn; trùng khoá nằm trong cùng lô. Đây là fixture tổng hợp
 * thay bản sao dữ liệu thật, không phải số bẩn thật.
 */
class LegacyDirtyDataAnalyzerScaleTest {

    private final LegacyDirtyDataAnalyzer analyzer =
            new LegacyDirtyDataAnalyzer();

    private RecordTypeDefinition orderType() {
        return definition("order",
                field("code", "string").required().unique()
                        .pattern("^SO-\\d+$").build(),
                field("total", "decimal").required().min("0")
                        .max("1000000").build(),
                field("qty", "integer").build(),
                field("dueDate", "date").build(),
                field("state", "Status").build(),
                field("customer", null).reference("customer").build(),
                field("lines", null).child("order-line", null).build());
    }

    private Map<String, Object> clean(int block, int idx) {
        Map<String, Object> data = new HashMap<>();
        data.put("code", "SO-" + (block * 1000 + idx));
        data.put("total", new BigDecimal("100.50"));
        data.put("qty", 2);
        data.put("dueDate", "2026-12-23");
        data.put("state", "NEW");
        return data;
    }

    private List<LegacyInstanceSample> block(int block) {
        List<LegacyInstanceSample> rows = new ArrayList<>(100);
        int idx = 0;
        for (int i = 0; i < 66; i++, idx++) {
            rows.add(sample(block, idx, clean(block, idx), null, null));
        }
        idx = add(rows, block, idx, 3, d -> d.put("total", "abc"));
        idx = add(rows, block, idx, 3, d -> d.remove("total"));
        idx = add(rows, block, idx, 3, d -> d.put("total", "123.45"));
        idx = add(rows, block, idx, 2, d -> d.put("dueDate", "23/12/2026"));
        idx = add(rows, block, idx, 2, d -> d.put("state", "PENDING"));
        idx = add(rows, block, idx, 2, d -> d.put("truongLa", "x"));
        idx = add(rows, block, idx, 2,
                d -> d.put("code", "so-" + block + "-" + rows.size()));
        idx = add(rows, block, idx, 2,
                d -> d.put("total", new BigDecimal("-5")));
        idx = add(rows, block, idx, 2, d -> d.put("customer", "khong-uuid"));
        idx = add(rows, block, idx, 2,
                d -> d.put("lines", List.of(Map.of("amount", 5))));
        for (int pair = 0; pair < 2; pair++) {
            for (int i = 0; i < 2; i++, idx++) {
                rows.add(sample(block, idx, clean(block, idx),
                        "BK-DUP-" + block + "-" + pair, null));
            }
        }
        for (int i = 0; i < 2; i++, idx++) {
            Map<String, Object> data = clean(block, idx);
            data.put("code", "SO-" + (900000 + block));
            rows.add(sample(block, idx, data, null, null));
        }
        for (int i = 0; i < 2; i++, idx++) {
            rows.add(sample(block, idx, clean(block, idx), null,
                    "EXT-DUP-" + block));
        }
        for (int i = 0; i < 3; i++, idx++) {
            Map<String, Object> data = clean(block, idx);
            data.remove("total");
            data.put("state", "XXX");
            data.put("la", 1);
            rows.add(sample(block, idx, data, null, null));
        }
        assertEquals(100, idx);
        return rows;
    }

    private interface Mutate {
        void apply(Map<String, Object> data);
    }

    private int add(List<LegacyInstanceSample> rows, int block, int idx,
                    int count, Mutate mutate) {
        for (int i = 0; i < count; i++, idx++) {
            Map<String, Object> data = clean(block, idx);
            mutate.apply(data);
            rows.add(sample(block, idx, data, null, null));
        }
        return idx;
    }

    private LegacyInstanceSample sample(int block, int idx,
                                        Map<String, Object> data,
                                        String business, String external) {
        return new LegacyInstanceSample("b" + block + "-" + idx,
                business != null ? business : "BK-" + block + "-" + idx,
                external != null ? external : "EXT-" + block + "-" + idx,
                data);
    }

    @Test
    void dirtyScale100kMatchesManifest() {
        Map<String, Long> perBlock = Map.ofEntries(
                Map.entry(DirtyDataReport.IssueClass.WRONG_TYPE, 3L),
                Map.entry(DirtyDataReport.IssueClass.MISSING_REQUIRED, 6L),
                Map.entry(DirtyDataReport.IssueClass.NUMERIC_AS_STRING, 3L),
                Map.entry(DirtyDataReport.IssueClass.INVALID_DATE, 2L),
                Map.entry(DirtyDataReport.IssueClass.UNKNOWN_ENUM, 5L),
                Map.entry(DirtyDataReport.IssueClass.UNKNOWN_FIELD, 5L),
                Map.entry(DirtyDataReport.IssueClass.INVALID_PATTERN, 2L),
                Map.entry(DirtyDataReport.IssueClass.OUT_OF_RANGE, 2L),
                Map.entry(DirtyDataReport.IssueClass.BROKEN_REFERENCE, 2L),
                Map.entry(DirtyDataReport.IssueClass.CHILD_DATA_EMBEDDED, 2L),
                Map.entry(DirtyDataReport.IssueClass.DUPLICATE_BUSINESS_KEY, 4L),
                Map.entry(DirtyDataReport.IssueClass.DUPLICATE_UNIQUE_FIELD, 2L),
                Map.entry(DirtyDataReport.IssueClass.DUPLICATE_EXTERNAL_ID, 2L));
        long start = System.nanoTime();
        for (int batch = 0; batch < 10; batch++) {
            List<LegacyInstanceSample> rows = new ArrayList<>(10000);
            for (int block = batch * 100; block < batch * 100 + 100; block++) {
                rows.addAll(block(block));
            }
            DirtyDataReport report = analyzer.analyze(orderType(),
                    dictionary(), rows, Map.of());
            assertEquals(10000, report.totalInstances());
            assertEquals(3400, report.dirtyInstances());
            perBlock.forEach((issueClass, count) -> assertEquals(
                    count * 100,
                    report.countsByClass().getOrDefault(issueClass, 0L),
                    issueClass));
            assertEquals(perBlock.size(), report.countsByClass().size());
        }
        System.out.println("dirty-scale 100k ms="
                + (System.nanoTime() - start) / 1_000_000);
    }
}
