package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportContentProfile;
import com.example.spike.report.domain.ReportTableLayout;

/**
 * Integrator wiring (2026-12-26): slice E intrinsic sizing feeds
 * ReportContentProfile, the solver surfaces FLOOR_OVERFLOW, and
 * the fragmentation planner feeds estimatePages. Merging slices
 * A-E must keep these live, not just present as classes.
 */
class ReportIrIntegratorWiringTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private Map<String, Object> def(String policy, double tableMm) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "integrator-sales");
        def.put("name", "Integrator sales");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "docs");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(field("code", "STRING")));
        dataset.put("detail", Map.of("childField", "lines",
                "fields", List.of(field("itemName", "STRING"),
                        field("amount", "MONEY"))));
        dataset.put("sort", List.of(Map.of("field", "code",
                "direction", "ASC")));
        def.put("dataset", dataset);
        if (policy != null) {
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("key", "byDoc");
            group.put("field", "code");
            group.put("repeatHeader", true);
            group.put("pageBreakPolicy", policy);
            def.put("groups", List.of(group));
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("widthMode", "CONTENT");
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("columns", List.of(
                Map.of("key", "itemName", "label", "Tên hàng",
                        "width", mm(tableMm * 0.7), "expression",
                        Map.of("kind", "FIELD", "ref", "itemName")),
                Map.of("key", "amount", "label", "Thành tiền",
                        "width", mm(tableMm * 0.3), "align", "RIGHT",
                        "format", "#,##0", "expression",
                        Map.of("kind", "FIELD", "ref", "amount"))));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "lines");
        tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0));
        tableEl.put("y", mm(0));
        tableEl.put("width", mm(tableMm));
        tableEl.put("height", mm(6));
        tableEl.put("table", table);
        def.put("bands", List.of(
                band("gh", "GROUP_HEADER", policy == null ? null
                        : "byDoc", 14),
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl)),
                band("gf", "GROUP_FOOTER", policy == null ? null
                        : "byDoc", 14)));
        return def;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double h) {
        return band(key, type, groupKey, h, List.of());
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double h,
            List<Map<String, Object>> elements) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key);
        b.put("type", type);
        if (groupKey != null) {
            b.put("groupKey", groupKey);
        }
        b.put("height", mm(h));
        b.put("elements", elements);
        return b;
    }

    private static List<Map<String, Object>> rows(int count) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", "HD-001");
            r.put("itemName",
                    "HD-2026/001-A màn hình cong siêu rộng " + i);
            r.put("amount", BigDecimal.valueOf(987654321000L));
            out.add(r);
        }
        return out;
    }

    @Test
    void profileFloorIsSegmentAwareNotWhitespace() {
        var profile = ReportContentProfile.profile(
                def("CONTINUOUS", 186), rows(20), Set.of());
        var item = profile.get("lines").get("itemName");
        var amount = profile.get("lines").get("amount");
        assertTrue(item.floorMm() < item.desiredMm(),
                "SKU segment floor < desired: " + item);
        assertTrue(item.floorMm() <= 28,
                "floor capped: " + item);
        // Money never segments: floor is the scale-font ratio of
        // the full formatted tail, never a clipped segment.
        assertTrue(amount.floorMm() >= 10
                        && amount.floorMm()
                                >= amount.desiredMm() * 0.44,
                "money floor theo scale-font: " + amount);
        System.out.println("INTEGRATOR profile item=" + item
                + " amount=" + amount);
    }

    @Test
    void solverSurfacesFloorOverflowWarning() {
        Map<String, Object> narrow = def("CONTINUOUS", 25);
        var profile = ReportContentProfile.profile(narrow, rows(20),
                Set.of());
        @SuppressWarnings("unchecked")
        Map<String, Object> tableEl = (Map<String, Object>)
                ((List<Map<String, Object>>) ((Map<String, Object>)
                        ((List<?>) narrow.get("bands")).get(1))
                        .get("elements")).get(0);
        var parsed = ReportTableLayout.parse(tableEl,
                List.of(field("itemName", "STRING"),
                        field("amount", "MONEY")),
                273, 0.01, 0, profile.get("lines"));
        assertTrue(parsed.result().diagnostics().stream()
                        .anyMatch(d -> "FLOOR_OVERFLOW"
                                .equals(d.code()) && !d.error()),
                "FLOOR_OVERFLOW warning: "
                        + parsed.result().diagnostics());
    }

    @Test
    void estimatePagesUsesFragmentationPlanner() throws Exception {
        int plain = JasperReportRenderer.estimatePages(
                def(null, 186), 120);
        int grouped = JasperReportRenderer.estimatePages(
                def("KEEP_TOGETHER", 186), 120);
        assertTrue(plain > 0 && grouped >= plain,
                "planner khong giam estimate: plain=" + plain
                        + " grouped=" + grouped);
        var print = new JasperReportRenderer().fill(
                def("KEEP_TOGETHER", 186), rows(120), Map.of());
        assertTrue(grouped <= print.getPages().size(),
                "estimate van la can duoi: est=" + grouped
                        + " actual=" + print.getPages().size());
        assertEquals(120, print.getPages().stream()
                .flatMap(p -> p.getElements().stream())
                .filter(e -> e instanceof
                        net.sf.jasperreports.engine.JRPrintText t
                        && t.getFullText().contains("HD-2026"))
                .count());
        System.out.println("INTEGRATOR estimate plain=" + plain
                + " grouped=" + grouped + " actual="
                + print.getPages().size());
    }
}
