package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportColumnLayout;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRElement;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignTextElement;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.type.HorizontalTextAlignEnum;
import net.sf.jasperreports.engine.type.SplitTypeEnum;
import net.sf.jasperreports.engine.type.TextAdjustEnum;
import net.sf.jasperreports.engine.type.VerticalTextAlignEnum;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Table definition geometry regression (2026-12-25): the preview
 * defect where the "Số lượng" header wrapped out of its band, plus
 * the column/row/cell contract around it — content-derived min
 * width, maxWidth, wrap modes, header/footer/group spans sharing
 * one solved geometry, repeat header/footer, empty master-detail
 * row, and PDF/XLSX/DOCX carrying the same column order and values.
 */
class ReportTableDefRegressionTest {

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> column(String key, String label,
            double width, Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", fld(key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> sum(String ref) {
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(fld(ref)));
    }

    /** Invoice table: item 58 + qty 22 + price 28 + amount 30 +
     *  vat 24 + total 24 = 186mm, footer label spans first three. */
    private static List<Map<String, Object>> invoiceColumns() {
        return List.of(
                column("itemName", "Tên hàng", 58, Map.of()),
                column("qty", "Số lượng", 22, Map.of(
                        "format", "#,##0.##", "align", "RIGHT")),
                column("unitPrice", "Đơn giá", 28, Map.of(
                        "format", "#,##0", "align", "RIGHT")),
                column("amount", "Thành tiền", 30, Map.of(
                        "format", "#,##0", "align", "RIGHT",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount"))),
                column("vatAmount", "Tiền VAT", 24, Map.of(
                        "format", "#,##0", "align", "RIGHT",
                        "footerExpression", sum("vatAmount"))),
                column("totalWithVat", "Tổng dòng", 24, Map.of(
                        "format", "#,##0", "align", "RIGHT",
                        "footerExpression", sum("totalWithVat"))));
    }

    private static Map<String, Object> definition(
            Map<String, Object> tableProps,
            List<Map<String, Object>> columns) {
        return definition(tableProps, columns, List.of());
    }

    private static Map<String, Object> definition(
            Map<String, Object> tableProps,
            List<Map<String, Object>> columns,
            List<Map<String, Object>> extraBands) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "table-def");
        def.put("name", "Table def");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "itemName", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "qty", "label", "Số lượng",
                                "type", "NUMBER"),
                        Map.of("key", "unitPrice", "label", "Đơn giá",
                                "type", "MONEY"),
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY"),
                        Map.of("key", "vatAmount", "label", "Tiền VAT",
                                "type", "MONEY"),
                        Map.of("key", "totalWithVat",
                                "label", "Tổng dòng", "type", "MONEY"),
                        Map.of("key", "note", "label", "Ghi chú",
                                "type", "STRING"),
                        Map.of("key", "salary", "label", "Lương",
                                "type", "MONEY", "sensitive", true))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "lines");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        Map<String, Object> props = new LinkedHashMap<>(tableProps);
        // Flatten structural/golden oracle: stamp FLATTEN
        // explicitly now that absent defaults to NATIVE.
        props.putIfAbsent("engine", "FLATTEN");
        props.putIfAbsent("repeatHeader", true);
        props.put("columns", columns);
        table.put("table", props);
        List<Map<String, Object>> bands = new ArrayList<>();
        bands.add(Map.of("key", "detail", "type", "DETAIL",
                "height", mm(6), "elements", List.of(table)));
        bands.addAll(extraBands);
        def.put("bands", bands);
        return def;
    }

    private static Map<String, Object> invoiceDefinition() {
        return definition(Map.of("footerLabel",
                Map.of("text", "TỔNG CỘNG", "colSpan", 3,
                        "align", "RIGHT")), invoiceColumns());
    }

    private static Map<String, Object> row(String item, Object qty,
            String price, String amount, String vat, String total) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("itemName", item);
        row.put("qty", qty == null ? null : new BigDecimal(qty.toString()));
        row.put("unitPrice", new BigDecimal(price));
        row.put("amount", new BigDecimal(amount));
        row.put("vatAmount", new BigDecimal(vat));
        row.put("totalWithVat", new BigDecimal(total));
        row.put("note", "ghi chú");
        return row;
    }

    /** Native table cells live inside JRPrintFrame: recurse
     *  so content assertions see them under the absent=NATIVE
     *  default as well as flatten. Frame-child coordinates
     *  stay frame-relative; geometry oracles stamp FLATTEN
     *  or accumulate offsets instead. */
    private static void collectTexts(
            List<JRPrintElement> elements,
            List<JRPrintText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(text);
            } else if (element instanceof JRPrintFrame frame) {
                collectTexts(frame.getElements(), out);
            }
        }
    }

    private static List<JRPrintText> texts(JasperPrint print, int page) {
        List<JRPrintText> out = new ArrayList<>();
        collectTexts(print.getPages().get(page).getElements(),
                out);
        return out;
    }

    private static String pageText(JasperPrint print, int page) {
        StringBuilder out = new StringBuilder();
        texts(print, page).forEach(t -> out.append(t.getFullText())
                .append('\n'));
        return out.toString();
    }

    private static JRDesignBand detailBand(JasperDesign design) {
        return (JRDesignBand) ((JRDesignSection) design
                .getDetailSection()).getBandsList().get(0);
    }

    // ---------- root cause: header wrap estimate ----------

    @Test
    void quantityHeaderWrapEstimateMatchesPrintedWrap() {
        // The defect: 18mm was estimated one line, printed two.
        assertEquals(2, ReportColumnLayout.headerLines("Số lượng", 18));
        assertEquals(1, ReportColumnLayout.headerLines("Số lượng", 22));
        assertEquals(1, ReportColumnLayout.headerLines("Tên hàng", 58));
        assertEquals(1, ReportColumnLayout.headerLines("Đơn giá", 28));
        assertEquals(2, ReportColumnLayout.headerLines(
                "Tổng giá trị\nthanh toán", 60));
    }

    @Test
    void narrowQuantityHeaderBandGrowsInsteadOfOverflowing()
            throws Exception {
        List<Map<String, Object>> columns = new ArrayList<>(
                invoiceColumns());
        columns.set(0, column("itemName", "Tên hàng", 62, Map.of()));
        columns.set(1, column("qty", "Số lượng", 18, Map.of(
                "format", "#,##0.##", "align", "RIGHT")));
        JasperDesign design = new JasperDesignCompiler()
                .compile(definition(Map.of(), columns));
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        int rowHeight = Math.min(18,
                Math.max(14, (int) Math.round(6 * 72.0 / 25.4)));
        assertEquals(2 * rowHeight, header.getHeight(),
                "header band holds both wrapped lines");
        JRDesignTextField qtyHeader = null;
        for (JRElement element : header.getElements()) {
            if (element instanceof JRDesignTextField text
                    && text.getExpression().getText()
                            .contains("Số lượng")) {
                qtyHeader = text;
            }
        }
        assertTrue(qtyHeader != null);
        assertEquals(header.getHeight(), qtyHeader.getHeight());
        assertEquals(HorizontalTextAlignEnum.CENTER,
                qtyHeader.getHorizontalTextAlign(),
                "header align defaults CENTER, not money RIGHT");
        assertEquals(VerticalTextAlignEnum.MIDDLE,
                qtyHeader.getVerticalTextAlign());
        // Detail qty keeps its own right alignment.
        JRDesignTextElement qtyDetail = (JRDesignTextElement)
                detailBand(design).getElements()[1];
        assertEquals(HorizontalTextAlignEnum.RIGHT,
                qtyDetail.getHorizontalTextAlign());
    }

    // ---------- width solver contract ----------

    @Test
    void contentMinFloorStopsQuantityCrushOnShrink() {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        Map<String, Object> def = definition(table, invoiceColumns());
        // Measured min-content floors at the 9pt cell default sum
        // to ~112mm, so 105mm must refuse (never crush); at 120mm
        // shrink keeps every floor.
        @SuppressWarnings("unchecked")
        Map<String, Object> element = ((List<Map<String, Object>>)
                ((List<Map<String, Object>>) def.get("bands")).get(0)
                        .get("elements")).get(0);
        element.put("width", mm(105));
        var refused = com.example.spike.report.domain.ReportTableLayout
                .parse(element, List.of(), 273, 0.01);
        assertFalse(refused.result().ok());
        element.put("width", mm(120));
        var parsed = com.example.spike.report.domain.ReportTableLayout
                .parse(element, List.of(), 273, 0.01);
        assertTrue(parsed.result().ok(),
                parsed.result().diagnostics().toString());
        assertTrue(parsed.result().leaf("qty").widthMm() >= 17,
                "qty floor: " + parsed.result().leaf("qty"));
        assertTrue(parsed.result().leaf("amount").widthMm() >= 20);
        assertTrue(parsed.result().totalMm() <= 120.01);
    }

    @Test
    void maxWidthCapsFlexAndMinGtMaxFails() {
        var capped = new ReportColumnLayout.Column("a", "a", 10, 50,
                false, 1, true, true, true, false, 60);
        var flex = new ReportColumnLayout.Column("b", "b", 10, 50,
                false, 1, true, true, true, false, 0);
        var result = ReportColumnLayout.solve(186, 273,
                List.of(capped, flex), List.of(),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR, 0.01);
        assertTrue(result.ok(), result.diagnostics().toString());
        assertEquals(60, result.leaf("a").widthMm(), 0.001);
        assertEquals(126, result.leaf("b").widthMm(), 0.001);

        var bad = new ReportColumnLayout.Column("a", "a", 80, 90,
                false, 0, true, true, true, false, 60);
        var refused = ReportColumnLayout.solve(186, 273, List.of(bad),
                List.of(),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR, 0.01);
        assertFalse(refused.ok());
        assertTrue(refused.diagnostics().stream()
                .anyMatch(d -> d.code().equals("MIN_GT_MAX")));
    }

    @Test
    void dynamicMoneyLeafGetsContentFloorNotTextFloor() {
        List<ReportColumnLayout.Diagnostic> diagnostics =
                new ArrayList<>();
        var template = new ReportColumnLayout.Column("dyn", "Động", 0,
                40, false, 0, true, true, true, false, 0);
        var expanded = ReportColumnLayout.expandDynamic(template,
                List.of(new ReportColumnLayout.DynamicField(
                        "amount", "Thành tiền", false, "#,##0")),
                java.util.Set.of(), diagnostics);
        assertEquals(1, expanded.size());
        assertTrue(expanded.get(0).minMm() >= 19.9,
                "money leaf floor: " + expanded.get(0).minMm());
    }

    @Test
    void rowNumberInsideSolverKeepsQuantityFloorAndContiguousPt()
            throws Exception {
        Map<String, Object> def = definition(Map.of(
                "rowNumber", Map.of("enabled", true, "label", "STT",
                        "widthMm", 12)), invoiceColumns());
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand detail = detailBand(design);
        assertEquals(7, detail.getElements().length, "STT + 6 columns");
        int x = 0;
        for (JRElement element : detail.getElements()) {
            assertEquals(x, element.getX(),
                    "cells share edges, no pt gaps/overlaps");
            x += element.getWidth();
        }
        assertEquals(Math.round(186 * 72.0 / 25.4), x, 1);
        // Qty is the third cell; its content floor kept it readable.
        assertTrue(detail.getElements()[2].getWidth()
                >= Math.round(18 * 72.0 / 25.4) - 1);
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        assertEquals(detail.getElements()[2].getX(),
                header.getElements()[2].getX());
        assertEquals(detail.getElements()[2].getWidth(),
                header.getElements()[2].getWidth());
    }

    // ---------- shared geometry header/detail/footer/group ----------

    @Test
    void headerDetailFooterShareEdgesAndFooterLabelSpans()
            throws Exception {
        JasperDesign design = new JasperDesignCompiler()
                .compile(invoiceDefinition());
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        JRDesignBand detail = detailBand(design);
        JRDesignBand summary = (JRDesignBand) design.getSummary();
        // Header and detail: identical x/width per column, contiguous.
        int x = 0;
        for (int i = 0; i < detail.getElements().length; i++) {
            assertEquals(x, detail.getElements()[i].getX());
            assertEquals(detail.getElements()[i].getX(),
                    header.getElements()[i].getX());
            assertEquals(detail.getElements()[i].getWidth(),
                    header.getElements()[i].getWidth());
            x += detail.getElements()[i].getWidth();
        }
        assertEquals(Math.round(186 * 72.0 / 25.4), x, 1);
        // Footer: label span (3 columns) + 3 totals on detail edges.
        assertEquals(4, summary.getElements().length);
        int labelWidth = detail.getElements()[0].getWidth()
                + detail.getElements()[1].getWidth()
                + detail.getElements()[2].getWidth();
        assertEquals(0, summary.getElements()[0].getX());
        assertEquals(labelWidth, summary.getElements()[0].getWidth());
        for (int i = 0; i < 3; i++) {
            assertEquals(detail.getElements()[3 + i].getX(),
                    summary.getElements()[1 + i].getX());
            assertEquals(detail.getElements()[3 + i].getWidth(),
                    summary.getElements()[1 + i].getWidth());
        }
    }

    @Test
    void columnGroupSpanAlignsAndBandGrowsWithLabel() throws Exception {
        Map<String, Object> def = definition(Map.of(
                "columnGroups", List.of(Map.of(
                        "key", "money", "label",
                        "Giá trị thanh toán của chứng từ bán hàng",
                        "children", List.of("amount", "vatAmount",
                                "totalWithVat")))),
                invoiceColumns());
        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        JRDesignBand detail = detailBand(design);
        JRElement span = header.getElements()[0];
        int expectedX = detail.getElements()[3].getX();
        int expectedWidth = detail.getElements()[3].getWidth()
                + detail.getElements()[4].getWidth()
                + detail.getElements()[5].getWidth();
        assertEquals(expectedX, span.getX());
        assertEquals(expectedWidth, span.getWidth());
        assertTrue(header.getHeight() > span.getHeight(),
                "group row + leaf row");
        assertEquals(span.getHeight() + detail.getElements()[0]
                .getHeight() > 0, true);
    }

    // ---------- wrap modes / validator fail-closed ----------

    @Test
    void wrapModesRenderAndValidatorRejectsUnsafeOnes()
            throws Exception {
        List<Map<String, Object>> columns = List.of(
                column("itemName", "Tên hàng", 60, Map.of(
                        "wrapMode", "ELLIPSIS")),
                column("note", "Ghi chú", 60, Map.of(
                        "wrapMode", "CLIP")),
                column("amount", "Thành tiền", 66, Map.of(
                        "format", "#,##0", "align", "RIGHT",
                        "wrapMode", "SCALE_FONT",
                        "footerExpression", sum("amount"))));
        Map<String, Object> def = definition(Map.of(), columns);
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand detail = detailBand(design);
        assertEquals(TextAdjustEnum.CUT_TEXT,
                ((JRDesignTextField) detail.getElements()[0])
                        .getTextAdjust());
        assertEquals(TextAdjustEnum.SCALE_FONT,
                ((JRDesignTextField) detail.getElements()[2])
                        .getTextAdjust());
        Map<String, Object> longRow = row(
                "Sản phẩm có tên rất dài vượt quá chiều rộng cột hiển thị",
                1, "1000", "1000", "100", "1100");
        longRow.put("note", "ghi chú dài ".repeat(10));
        JasperPrint print = new JasperReportRenderer().fill(def,
                List.of(longRow), Map.of());
        String text = pageText(print, 0);
        assertTrue(text.contains("…"), "ellipsis marker: " + text);
        assertFalse(text.contains("chiều rộng cột hiển thị"),
                "ellipsised tail not printed");

        // Unsafe / unsupported contracts fail closed.
        assertFalse(validateWith(column("amount", "Tiền", 60, Map.of(
                "format", "#,##0", "wrapMode", "CLIP"))).isEmpty());
        assertFalse(validateWith(column("amount", "Tiền", 60, Map.of(
                "format", "#,##0", "wrapMode", "ELLIPSIS"))).isEmpty());
        assertTrue(validateWith(column("itemName", "Tên", 60, Map.of(
                "colSpan", 2))).stream().anyMatch(e -> e.code()
                        .equals("REPORT_TABLE_SPAN_UNSUPPORTED")));
        assertFalse(validateWith(column("itemName", "Tên", 60, Map.of(
                "wrapMode", "BOUNCE"))).isEmpty());
        assertFalse(validateWith(column("itemName", "Tên", 60, Map.of(
                "minWidth", mm(80), "maxWidth", mm(50)))).isEmpty());
        Map<String, Object> covering = definition(Map.of(
                "footerLabel", Map.of("text", "TỔNG", "colSpan", 5)),
                invoiceColumns());
        assertFalse(new ReportDefinitionValidator().validate(covering)
                .isEmpty(), "label covering a total cell refused");
    }

    private List<com.example.spike.report.api.ReportValidationError>
            validateWith(Map<String, Object> single) {
        return new ReportDefinitionValidator().validate(
                definition(Map.of(), List.of(single)));
    }

    // ---------- row height / stretch / keep ----------

    @Test
    void multilineRowStretchesEveryCellAndKeepsTogether()
            throws Exception {
        Map<String, Object> def = invoiceDefinition();
        JasperDesign design = new JasperDesignCompiler().compile(def);
        assertEquals(SplitTypeEnum.PREVENT,
                detailBand(design).getSplitType());
        Map<String, Object> tall = row(
                "Gạch ốp lát 60x60 men bóng\nĐóng gói cẩn thận\n"
                        + "Giao trong giờ hành chính tại kho trung tâm",
                2, "500000", "1000000", "100000", "1100000");
        JasperPrint print = new JasperReportRenderer().fill(def,
                List.of(tall), Map.of());
        List<JRPrintText> page = texts(print, 0);
        JRPrintText item = page.stream()
                .filter(t -> t.getFullText().contains("Gạch"))
                .findFirst().orElseThrow();
        JRPrintText qty = page.stream()
                .filter(t -> t.getFullText().equals("2"))
                .findFirst().orElseThrow();
        assertTrue(item.getHeight() > 20,
                "row grew: " + item.getHeight());
        assertEquals(item.getHeight(), qty.getHeight(),
                "qty cell border stretches to row height");
        assertEquals(item.getY(), qty.getY());
    }

    @Test
    void borderPaddingAndVerticalAlignFromContract() throws Exception {
        List<Map<String, Object>> columns = new ArrayList<>(
                invoiceColumns());
        columns.set(0, column("itemName", "Tên hàng", 58, Map.of(
                "verticalAlign", "BOTTOM")));
        Map<String, Object> def = definition(Map.of("style", Map.of(
                "borderPreset", "OUTER", "cellPaddingPt", 6,
                "cellPaddingVerticalPt", 3)), columns);
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        JRDesignTextElement first = (JRDesignTextElement)
                header.getElements()[0];
        JRDesignTextElement middle = (JRDesignTextElement)
                header.getElements()[1];
        JRDesignTextElement last = (JRDesignTextElement)
                header.getElements()[5];
        assertEquals(6, first.getLineBox().getLeftPadding());
        assertEquals(3, first.getLineBox().getTopPadding());
        assertTrue(first.getLineBox().getLeftPen().getLineWidth() > 0);
        assertEquals(0f, middle.getLineBox().getLeftPen()
                .getLineWidth());
        assertTrue(last.getLineBox().getRightPen().getLineWidth() > 0);
        JRDesignTextElement detailFirst = (JRDesignTextElement)
                detailBand(design).getElements()[0];
        assertEquals(VerticalTextAlignEnum.BOTTOM,
                detailFirst.getVerticalTextAlign());
    }

    // ---------- master-detail fixture golden ----------

    @Test
    void masterDetailFixtureNoBlankRowNoDuplicateTotal()
            throws Exception {
        Path path = Path.of("..", "..", "..", "contracts", "report",
                "examples", "sales-invoice-master-detail.report.json");
        if (!Files.exists(path)) {
            path = Path.of("contracts", "report", "examples",
                    "sales-invoice-master-detail.report.json");
        }
        Map<String, Object> def = new ObjectMapper().readValue(
                Files.readString(path),
                new TypeReference<Map<String, Object>>() {
                });
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        // Blank bordered-cell oracle below is flatten
        // lowering; the absent-engine sales fixture would
        // now migrate to the native table component.
        stampFlatten(def);
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(masterRow("HD-001", "Sản phẩm A", "2", "1000000",
                "2000", "1002000", false));
        rows.add(masterRow("HD-001", "Dịch vụ B", "2", "2000000",
                "1000", "2001000", false));
        rows.add(masterRow("HD-002", null, null, null, null, null,
                true));
        rows.add(masterRow("HD-003", "Sản phẩm C", "1", "500000",
                "500", "500500", false));
        JasperPrint print = new JasperReportRenderer().fill(def, rows,
                Map.of());
        // Master-detail default NEW_PAGE_PER_GROUP (2026-12-26):
        // each document starts a fresh page, so inspect all pages.
        String text = "";
        for (int i = 0; i < print.getPages().size(); i++) {
            text += pageText(print, i) + "\n";
        }
        assertTrue(text.contains("Số lượng"), text);
        assertTrue(text.contains("HD-002"), "empty master header");
        assertTrue(print.getPages().size() >= 3,
                "moi chung tu mot trang: " + print.getPages().size());
        long grandLabels = java.util.stream.IntStream
                .range(0, print.getPages().size())
                .mapToObj(i -> texts(print, i))
                .flatMap(java.util.List::stream)
                .filter(t -> t.getFullText().contains("TỔNG CỘNG"))
                .count();
        assertEquals(1, grandLabels,
                "one grand total row, not authored + auto duplicate");
        var blankCells = java.util.stream.IntStream
                .range(0, print.getPages().size())
                .mapToObj(i -> texts(print, i))
                .flatMap(java.util.List::stream)
                .filter(t -> t.getFullText().isBlank()).toList();
        assertEquals(0, blankCells.size(),
                "no blank bordered detail/footer cells at "
                        + blankCells.stream().map(t -> t.getX() + ","
                                + t.getY() + " " + t.getWidth() + "x"
                                + t.getHeight()).toList()
                        + ": " + text);
    }

    @SuppressWarnings("unchecked")
    private static void stampFlatten(Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>)
                            band.get("elements")) {
                if ("TABLE".equals(element.get("type"))) {
                    ((Map<String, Object>) element.get("table"))
                            .put("engine", "FLATTEN");
                }
            }
        }
    }

    private static Map<String, Object> masterRow(String code,
            String item, String qty, String amount, String vat,
            String total, boolean empty) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("customerName", "Công ty TNHH Minh Anh");
        row.put("issueDate", java.time.LocalDate.of(2026, 12, 25));
        row.put("note", "Hoá đơn tích hợp");
        row.put("itemName", item);
        row.put("qty", qty == null ? null : new BigDecimal(qty));
        row.put("unitPrice", amount == null ? null
                : new BigDecimal("500000"));
        row.put("amount", amount == null ? null
                : new BigDecimal(amount));
        row.put("vatAmount", vat == null ? null : new BigDecimal(vat));
        row.put("totalWithVat", total == null ? null
                : new BigDecimal(total));
        row.put("__detailEmpty", empty);
        return row;
    }

    // ---------- pagination + repeat footer ----------

    @Test
    void pagination120RepeatsHeaderAndPageFooter() throws Exception {
        Map<String, Object> def = definition(Map.of(
                "footerMode", "PAGE",
                "footerLabel", Map.of("text", "TỔNG CỘNG",
                        "colSpan", 3, "align", "RIGHT")),
                invoiceColumns());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 120; i++) {
            rows.add(row("Hàng " + i, 1, "100000", "100000", "10000",
                    "110000"));
        }
        JasperPrint print = new JasperReportRenderer().fill(def, rows,
                Map.of());
        assertTrue(print.getPages().size() >= 3,
                "pages: " + print.getPages().size());
        for (int page = 0; page < print.getPages().size(); page++) {
            String text = pageText(print, page);
            assertTrue(text.contains("Số lượng"),
                    "column header repeats page " + (page + 1));
            assertTrue(text.contains("TỔNG CỘNG"),
                    "footer repeats page " + (page + 1));
            // footerMode PAGE = cong chuyen trang: cumulative to
            // page end, grand total only once detail is complete.
            if (page == print.getPages().size() - 1) {
                assertTrue(text.contains("12.000.000"),
                        "grand total on last page: " + text);
            } else if (page == 0) {
                assertFalse(text.contains("12.000.000"),
                        "first page shows carry, not grand: " + text);
            }
        }
    }

    @Test
    void pagination1000RowsKeepsHeaderFooterAndLastRow()
            throws Exception {
        Map<String, Object> def = invoiceDefinition();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 1000; i++) {
            rows.add(row("Hàng " + i, 1, "1000", "1000", "100",
                    "1100"));
        }
        JasperPrint print = new JasperReportRenderer().fill(def, rows,
                Map.of());
        int pages = print.getPages().size();
        assertTrue(pages >= 20, "pages: " + pages);
        for (int page = 0; page < pages; page++) {
            assertTrue(pageText(print, page).contains("Số lượng"),
                    "header page " + (page + 1));
        }
        String last = pageText(print, pages - 1);
        assertTrue(last.contains("Hàng 1000"), last);
        assertTrue(last.contains("TỔNG CỘNG"), last);
        assertTrue(last.contains("1.000.000"), "grand amount: " + last);
    }

    @Test
    void footerModeNoneLeavesAuthoredSummaryAlone() throws Exception {
        Map<String, Object> summary = Map.of("key", "summary",
                "type", "SUMMARY", "height", mm(8),
                "elements", List.of(Map.of(
                        "key", "sumText", "type", "TEXT",
                        "text", "TỔNG TỰ KHAI", "x", mm(0), "y", mm(0),
                        "width", mm(100), "height", mm(6))));
        Map<String, Object> def = definition(Map.of(
                "footerMode", "NONE",
                "footerLabel", Map.of("text", "TỔNG TỰ ĐỘNG",
                        "colSpan", 3)), invoiceColumns(),
                List.of(summary));
        JasperPrint print = new JasperReportRenderer().fill(def,
                List.of(row("Hàng", 1, "1000", "1000", "100", "1100")),
                Map.of());
        String text = pageText(print, 0);
        assertTrue(text.contains("TỔNG TỰ KHAI"), text);
        assertFalse(text.contains("TỔNG TỰ ĐỘNG"), text);
    }

    // ---------- dynamic columns ----------

    @Test
    void dynamicColumnsShareGeometryAndExcludeSensitive()
            throws Exception {
        Map<String, Object> dynamic = column("dyn", "Cột động", 30,
                Map.of("dynamic", true));
        dynamic.put("expression", Map.of("kind", "FIELD", "ref", "*"));
        Map<String, Object> def = definition(Map.of(
                "overflowPolicy", "SHRINK_PROPORTIONAL"),
                List.of(column("itemName", "Tên hàng", 60, Map.of()),
                        dynamic));
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        JRDesignBand detail = detailBand(design);
        assertEquals(detail.getElements().length,
                header.getElements().length);
        List<String> labels = new ArrayList<>();
        int x = 0;
        for (int i = 0; i < detail.getElements().length; i++) {
            assertEquals(x, detail.getElements()[i].getX());
            assertEquals(detail.getElements()[i].getX(),
                    header.getElements()[i].getX());
            x += detail.getElements()[i].getWidth();
            labels.add(((JRDesignTextField) header.getElements()[i])
                    .getExpression().getText());
        }
        assertFalse(labels.toString().contains("Lương"),
                "sensitive field never expands: " + labels);
        assertTrue(x <= Math.round(186 * 72.0 / 25.4) + 1);
    }

    // ---------- formats: same order, same values ----------

    @Test
    void pdfXlsxDocxSameColumnOrderAndValues() throws Exception {
        Map<String, Object> def = invoiceDefinition();
        List<Map<String, Object>> rows = List.of(
                row("=SUM(A1:A9) Sơn nước", null, "500000",
                        "-123456789", "-12345679", "-135802468"),
                row("Hàng thường\nhai dòng", "2.5", "400000",
                        "1000000", "100000", "1100000"));
        JasperReportRenderer renderer = new JasperReportRenderer();

        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        PdfReader reader = new PdfReader(pdf);
        String pdfText = new PdfTextExtractor(reader)
                .getTextFromPage(1);
        assertOrder(pdfText, "Tên hàng", "Số lượng", "Thành tiền");
        assertTrue(pdfText.contains("-123.456.789"), pdfText);
        assertFalse(pdfText.contains("null"), pdfText);

        byte[] xlsx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.XLSX);
        String xlsxXml = unzipText(xlsx, ".xml");
        assertFalse(xlsxXml.contains("<f>"),
                "no live Excel formula");
        assertTrue(xlsxXml.contains("'=SUM(A1:A9)")
                        || xlsxXml.contains("&apos;=SUM(A1:A9)"),
                "formula text neutralised");
        assertTrue(xlsxXml.contains("t=\"n\"><v>-1.23456789E8</v>"),
                "xlsx amount stays numeric cell: " + xlsxXml);
        assertTrue(xlsxXml.contains("t=\"n\"><v>1000000.0</v>"),
                "xlsx second amount numeric cell");

        byte[] docx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.DOCX);
        String docxXml = unzipText(docx, ".xml");
        assertOrder(docxXml, "Tên hàng", "Số lượng", "Thành tiền");
        assertTrue(docxXml.contains("-123.456.789"), docxXml);
    }

    private static void assertOrder(String text, String... parts) {
        int previous = -1;
        for (String part : parts) {
            int index = text.indexOf(part);
            assertTrue(index > previous,
                    part + " out of order in: " + text);
            previous = index;
        }
    }

    private static String unzipText(byte[] zip, String suffix)
            throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                byte[] bytes = in.readAllBytes();
                if (entry.getName().endsWith(suffix)) {
                    out.append(new String(bytes,
                            StandardCharsets.UTF_8));
                }
            }
        }
        return out.toString();
    }

    @Test
    void sortedDetailCellsAreContiguousGolden() throws Exception {
        // Golden geometry for the invoice table at 186mm: edges in pt
        // derived once from cumulative mm, shared by every band.
        JasperDesign design = new JasperDesignCompiler()
                .compile(invoiceDefinition());
        List<JRElement> cells = new ArrayList<>(
                List.of(detailBand(design).getElements()));
        cells.sort(Comparator.comparingInt(JRElement::getX));
        int[] expectedWidthsMm = {58, 22, 28, 30, 24, 24};
        int cumulative = 0;
        for (int i = 0; i < cells.size(); i++) {
            int expectedX = (int) Math.round(
                    cumulative * 72.0 / 25.4);
            cumulative += expectedWidthsMm[i];
            int expectedEnd = (int) Math.round(
                    cumulative * 72.0 / 25.4);
            assertEquals(expectedX, cells.get(i).getX());
            assertEquals(expectedEnd - expectedX,
                    cells.get(i).getWidth());
        }
    }
}
