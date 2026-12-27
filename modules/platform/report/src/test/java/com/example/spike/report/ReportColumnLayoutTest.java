package com.example.spike.report;

import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportColumnLayout;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.JRElement;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.design.JasperDesign;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P0 column layout tree/width solver: pure solver boundaries plus
 *  validator/compiler sharing one layout across all table bands. */
class ReportColumnLayoutTest {

    private static ReportColumnLayout.Column col(String key, double min,
                                                 double preferred) {
        return new ReportColumnLayout.Column(key, key, min, preferred,
                false, 0, true, true, true, false);
    }

    private static ReportColumnLayout.Column flex(String key, double min,
                                                  double preferred,
                                                  double weight) {
        return new ReportColumnLayout.Column(key, key, min, preferred,
                false, weight, true, true, true, false);
    }

    private static ReportColumnLayout.Result solve(double usable,
            List<ReportColumnLayout.Column> columns,
            ReportColumnLayout.OverflowPolicy policy) {
        return ReportColumnLayout.solve(usable, 273, columns, List.of(),
                policy, 0.01);
    }

    @Test
    void exactFitAndLegacySurplusKeepAuthoredWidths() {
        var exact = solve(100, List.of(col("a", 10, 60), col("b", 10, 40)),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR);
        assertTrue(exact.ok());
        assertEquals(100, exact.totalMm(), 0.001);
        assertEquals(60, exact.leaf("b").xMm(), 0.001);

        var surplus = solve(186, List.of(col("a", 10, 60), col("b", 10, 40)),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR);
        assertTrue(surplus.ok());
        assertEquals(100, surplus.totalMm(), 0.001);
        assertEquals(86, surplus.leftoverMm(), 0.001);
    }

    @Test
    void flexSurplusRoundingResidueGoesToLastFlexColumn() {
        double quantum = 25.4 / 72.0;
        var result = ReportColumnLayout.solve(186, 273,
                List.of(flex("a", 20, 50, 1), flex("b", 20, 50, 1),
                        flex("c", 20, 50, 1)),
                List.of(), ReportColumnLayout.OverflowPolicy.DESIGN_ERROR,
                quantum);
        assertTrue(result.ok());
        double expected = Math.floor(186 / quantum) * quantum;
        assertEquals(expected, result.totalMm(), 0.001);
        double sum = result.leaves().stream()
                .mapToDouble(ReportColumnLayout.Leaf::widthMm).sum();
        assertEquals(expected, sum, 0.001);
        assertTrue(Math.abs(result.leaf("c").widthMm()
                - result.leaf("a").widthMm()) < 0.2);
    }

    @Test
    void shrinkProportionalRespectsMinAndFixed() {
        var fixed = new ReportColumnLayout.Column("f", "f", 40, 40, true,
                5, true, true, true, false);
        var result = solve(100, List.of(fixed, col("a", 30, 80),
                col("b", 10, 40)),
                ReportColumnLayout.OverflowPolicy.SHRINK_PROPORTIONAL);
        assertTrue(result.ok(), result.diagnostics().toString());
        assertEquals(40, result.leaf("f").widthMm(), 0.001);
        assertTrue(result.leaf("a").widthMm() >= 30);
        assertTrue(result.totalMm() <= 100.01);
    }

    @Test
    void overflowNeverCutsColumnSilently() {
        var design = solve(100, List.of(col("a", 60, 60), col("b", 60, 60)),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR);
        assertFalse(design.ok());
        assertEquals(2, design.leaves().size());

        var shrink = solve(100, List.of(col("a", 60, 60), col("b", 60, 60)),
                ReportColumnLayout.OverflowPolicy.SHRINK_PROPORTIONAL);
        assertFalse(shrink.ok());
        assertTrue(shrink.diagnostics().stream()
                .anyMatch(d -> d.code().equals("OVERFLOW_MIN")));

        var fixedTooWide = solve(100, List.of(
                new ReportColumnLayout.Column("f", "f", 120, 120, true, 0,
                        true, true, true, false)),
                ReportColumnLayout.OverflowPolicy.SHRINK_PROPORTIONAL);
        assertFalse(fixedTooWide.ok());
    }

    @Test
    void minGreaterThanPreferredClampsWithDiagnostic() {
        var result = solve(100, List.of(col("a", 50, 30)),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR);
        assertTrue(result.ok());
        assertEquals(50, result.leaf("a").widthMm(), 0.001);
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("MIN_GT_PREFERRED")));
    }

    @Test
    void headerWrapEstimatesVietnameseLongLabel() {
        var column = new ReportColumnLayout.Column("a",
                "Tổng giá trị thanh toán còn phải thu của khách hàng",
                20, 30, false, 0, true, true, true, false);
        var result = solve(30, List.of(column, col("b", 10, 30)),
                ReportColumnLayout.OverflowPolicy.HEADER_WRAP);
        assertTrue(result.ok(), result.diagnostics().toString());
        assertTrue(result.leaf("a").headerLines() >= 2);
        assertTrue(result.leaf("a").headerWrap());
        assertTrue(ReportColumnLayout.headerLines(
                "Khách hàng", 60) == 1);
    }

    @Test
    void landscapeAndSplitPolicies() {
        var columns = List.of(col("a", 80, 120), col("b", 80, 120));
        var landscape = ReportColumnLayout.solve(186, 273, columns,
                List.of(), ReportColumnLayout.OverflowPolicy.LANDSCAPE,
                0.01);
        assertTrue(landscape.ok());
        assertTrue(landscape.landscapeSuggested());
        assertEquals(273, landscape.usableMm(), 0.001);

        var split = solve(186, columns,
                ReportColumnLayout.OverflowPolicy.SPLIT_HORIZONTAL);
        assertTrue(split.ok());
        assertEquals(List.of(List.of("a"), List.of("b")), split.pages());
        assertEquals(0, split.leaf("b").xMm(), 0.001);
        assertEquals(1, split.leaf("b").page());
    }

    @Test
    void nestedGroupsHiddenAndManyColumns() {
        List<ReportColumnLayout.Column> columns = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            columns.add(flex("c" + i, 2, 3, 1));
        }
        var many = solve(186, columns,
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR);
        assertTrue(many.ok());
        assertEquals(186, many.totalMm(), 0.01);

        var hidden = new ReportColumnLayout.Column("secret", "Lương",
                10, 50, false, 0, true, true, false, true);
        var groups = List.of(new ReportColumnLayout.Group("outer", "Ngoài",
                List.of("a", new ReportColumnLayout.Group("inner", "Trong",
                        List.of("b", "c")))));
        var result = ReportColumnLayout.solve(100, 273,
                List.of(col("a", 10, 30), hidden, col("b", 10, 30),
                        col("c", 10, 40)),
                groups, ReportColumnLayout.OverflowPolicy.DESIGN_ERROR,
                0.01);
        assertTrue(result.ok(), result.diagnostics().toString());
        assertEquals(null, result.leaf("secret"));
        assertEquals(100, result.totalMm(), 0.001);
        var outer = result.spans().stream()
                .filter(s -> s.key().equals("outer")).findFirst().orElseThrow();
        var inner = result.spans().stream()
                .filter(s -> s.key().equals("inner")).findFirst().orElseThrow();
        assertEquals(0, outer.xMm(), 0.001);
        assertEquals(100, outer.widthMm(), 0.001);
        assertEquals(30, inner.xMm(), 0.001);
        assertEquals(70, inner.widthMm(), 0.001);
        assertTrue(result.diagnostics().stream()
                .noneMatch(d -> d.message().contains("Lương")));
    }

    @Test
    void dynamicExpansionExcludesSensitiveWithoutLeaking() {
        List<ReportColumnLayout.Diagnostic> diagnostics = new ArrayList<>();
        var expanded = ReportColumnLayout.expandDynamic(col("dyn", 10, 30),
                List.of(new ReportColumnLayout.DynamicField(
                                "customer", "Khách hàng", false),
                        new ReportColumnLayout.DynamicField(
                                "salary", "Lương nhạy cảm", true),
                        new ReportColumnLayout.DynamicField(
                                "amount", "Số tiền", false),
                        new ReportColumnLayout.DynamicField(
                                "amount", "Số tiền trùng", false)),
                Set.of("customer"), diagnostics);
        assertEquals(List.of("amount"),
                expanded.stream().map(ReportColumnLayout.Column::key)
                        .toList());
        assertTrue(diagnostics.stream().noneMatch(d ->
                d.message().contains("salary")
                        || d.message().contains("Lương")));
    }

    @Test
    void zoomScalesUsableWidthProportionally() {
        var columns = List.of(flex("a", 10, 40, 1), flex("b", 10, 40, 3));
        var at100 = solve(186, columns,
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR);
        var at150 = solve(186 / 1.5, columns,
                ReportColumnLayout.OverflowPolicy.SHRINK_PROPORTIONAL);
        assertEquals(186, at100.totalMm(), 0.01);
        assertTrue(at150.totalMm() <= 124.01);
        assertTrue(at150.leaf("b").widthMm()
                > at150.leaf("a").widthMm());
    }

    // ---- validator + compiler share one layout ----

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> column(String key, String label,
                                              String ref, double width,
                                              Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", Map.of("kind", "FIELD", "ref", ref));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> definition(
            Map<String, Object> table, double tableWidth) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "cot-bang");
        def.put("name", "Cột bảng");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "customer", "label", "Khách hàng",
                                "type", "STRING"),
                        Map.of("key", "region", "label", "Khu vực",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "MONEY"),
                        Map.of("key", "salary", "label", "Lương",
                                "type", "MONEY", "sensitive", true)),
                "sort", List.of(Map.of("field", "region",
                        "direction", "ASC"))));
        def.put("groups", List.of(Map.of("key", "byRegion",
                "field", "region", "repeatHeader", true)));
        Map<String, Object> tableElement = new LinkedHashMap<>();
        tableElement.put("key", "bang");
        tableElement.put("type", "TABLE");
        tableElement.put("x", mm(0));
        tableElement.put("y", mm(0));
        tableElement.put("width", mm(tableWidth));
        tableElement.put("height", mm(6));
        Map<String, Object> tableProps =
                new LinkedHashMap<>(table);
        // Flatten compiler geometry oracle: stamp FLATTEN
        // explicitly now that absent defaults to NATIVE.
        tableProps.putIfAbsent("engine", "FLATTEN");
        tableElement.put("table", tableProps);
        def.put("bands", List.of(Map.of("key", "detail", "type", "DETAIL",
                "height", mm(8), "elements", List.of(tableElement))));
        return def;
    }

    private static Map<String, Object> sumAmount() {
        return Map.of("kind", "FUNCTION", "function", "SUM", "args",
                List.of(Map.of("kind", "FIELD", "ref", "amount")));
    }

    @Test
    void compilerBandsShareSolvedGeometryAndHideColumn() throws Exception {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("columns", List.of(
                column("customer", "Khách hàng", "customer", 90,
                        Map.of("minWidth", mm(40), "flexWeight", 1)),
                column("hiddenSalary", "Lương nhạy cảm", "salary", 50,
                        Map.of("visible", false)),
                column("amount", "Số tiền", "amount", 50,
                        Map.of("fixed", true, "align", "RIGHT",
                                "footerExpression", sumAmount(),
                                "groupFooterExpression", sumAmount()))));
        table.put("columnGroups", List.of(Map.of("key", "outer",
                "label", "Thông tin", "children",
                List.of("customer", Map.of("key", "inner",
                        "label", "Giá trị", "children",
                        List.of("amount"))))));
        Map<String, Object> def = definition(table, 186);

        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.isEmpty(), errors.toString());

        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        List<String> headerTexts = new ArrayList<>();
        for (JRElement element : header.getElements()) {
            if (element instanceof JRDesignTextField text
                    && text.getExpression() != null) {
                headerTexts.add(text.getExpression().getText()
                        .replace("\"", ""));
            }
        }
        assertTrue(headerTexts.containsAll(
                List.of("Thông tin", "Giá trị", "Khách hàng", "Số tiền")));
        assertFalse(headerTexts.contains("Lương nhạy cảm"));

        JRDesignBand detail = (JRDesignBand) ((JRDesignSection)
                design.getDetailSection()).getBandsList().get(0);
        assertEquals(2, detail.getElements().length);
        JRElement detailAmount = detail.getElements()[1];
        JRDesignBand summary = (JRDesignBand) design.getSummary();
        assertEquals(2, summary.getElements().length, "blank footer cell keeps border continuous");
        assertEquals(detailAmount.getX(), summary.getElements()[1].getX());
        assertEquals(detailAmount.getWidth(),
                summary.getElements()[1].getWidth());
        // Flex customer absorbs surplus: total fills 186mm in pt.
        int totalPt = detail.getElements()[0].getWidth()
                + detailAmount.getWidth();
        assertEquals(Math.round(186 * 72.0 / 25.4), totalPt, 1);

        JRDesignBand groupFooter = (JRDesignBand) ((JRDesignSection)
                design.getGroupsMap().get("byRegion")
                        .getGroupFooterSection()).getBandsList().get(0);
        assertEquals(2, groupFooter.getElements().length);
        assertEquals(detailAmount.getX(),
                groupFooter.getElements()[1].getX());
        assertEquals(detailAmount.getWidth(),
                groupFooter.getElements()[1].getWidth());
        assertTrue(design.getVariablesMap().values().stream().anyMatch(v ->
                "byRegion".equals(v.getResetGroup())));
    }

    @Test
    void landscapePolicyFlipsPageAndSplitIsExplicitError()
            throws Exception {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("overflowPolicy", "LANDSCAPE");
        table.put("columns", List.of(
                column("customer", "Khách hàng", "customer", 140, Map.of()),
                column("amount", "Số tiền", "amount", 100, Map.of())));
        Map<String, Object> def = definition(table, 186);
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.isEmpty(), errors.toString());
        JasperDesign design = new JasperDesignCompiler().compile(def);
        assertTrue(design.getPageWidth() > design.getPageHeight());

        table.put("overflowPolicy", "SPLIT_HORIZONTAL");
        // definition() copies the table (stamping FLATTEN), so
        // rebuild instead of mutating the aliased map.
        def = definition(table, 186);
        var splitErrors = new ReportDefinitionValidator().validate(def);
        assertTrue(splitErrors.stream().anyMatch(e ->
                e.code().equals("REPORT_TABLE_SPLIT_UNSUPPORTED")),
                splitErrors.toString());
    }

    @Test
    void dynamicColumnExpandsWithoutSensitiveField() throws Exception {
        Map<String, Object> dynamic = column("dyn", "Cột động", "*", 40,
                Map.of("dynamic", true, "minWidth", mm(20)));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("columns", List.of(
                column("customer", "Khách hàng", "customer", 60,
                        Map.of()), dynamic));
        Map<String, Object> def = definition(table, 186);
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.isEmpty(), errors.toString());
        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        List<String> texts = new ArrayList<>();
        for (JRElement element : header.getElements()) {
            if (element instanceof JRDesignTextField text
                    && text.getExpression() != null) {
                texts.add(text.getExpression().getText()
                        .replace("\"", ""));
            }
        }
        // customer explicit; dynamic adds region + amount, never salary.
        assertEquals(List.of("Khách hàng", "Khu vực", "Số tiền"), texts);
    }
}
