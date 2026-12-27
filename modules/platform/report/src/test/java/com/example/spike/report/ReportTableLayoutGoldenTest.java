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
import com.example.spike.report.domain.ReportTextMetrics;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignTextElement;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.type.SplitTypeEnum;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Golden corpus for the unified table layout contract: measured
 * font metrics, min-content floor, row/cell defs, and the same row
 * set + totals across PDF/XLSX/DOCX for multiline, long-token,
 * Unicode, big-number and null cells, plus 1,000-row pagination
 * and the master-detail fixture quantity column.
 */
class ReportTableLayoutGoldenTest {

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> column(String key, String label,
            double width, Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", Map.of("kind", "FIELD", "ref", key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> definition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "table-layout-golden");
        def.put("name", "Table layout golden");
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
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY"),
                        Map.of("key", "note", "label", "Ghi chú",
                                "type", "STRING"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "lines");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        Map<String, Object> props = new LinkedHashMap<>();
        // Golden corpus is the flatten lowering oracle:
        // stamp FLATTEN now that absent defaults to NATIVE.
        props.put("engine", "FLATTEN");
        props.put("repeatHeader", true);
        props.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        props.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 2, "align", "RIGHT"));
        props.put("rows", Map.of(
                "detail", Map.of("minHeightMm", 8,
                        "splitPolicy", "PREVENT",
                        "minRowsAtPageStart", 2,
                        "minRowsAtPageEnd", 1),
                "header", Map.of("minHeightMm", 9),
                "footer", Map.of("minHeightMm", 9,
                        "keepTogether", true)));
        props.put("columns", List.of(
                column("itemName", "Tên hàng", 70, Map.of(
                        "flexWeight", 1,
                        "cell", Map.of("paddingPt", 6,
                                "fontSizePt", 10))),
                column("qty", "Số lượng", 22, Map.of(
                        "format", "#,##0.##", "align", "RIGHT",
                        "headerAlign", "CENTER",
                        "verticalAlign", "MIDDLE")),
                column("amount", "Thành tiền", 34, Map.of(
                        "format", "#,##0", "align", "RIGHT",
                        "footerExpression", Map.of("kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(Map.of("kind", "FIELD",
                                        "ref", "amount"))))),
                column("note", "Ghi chú", 60, Map.of(
                        "wrapMode", "WRAP"))));
        table.put("table", props);
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(6),
                "elements", List.of(table))));
        return def;
    }

    private static Map<String, Object> row(String item, Object qty,
            String amount, String note) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("itemName", item);
        row.put("qty", qty == null ? null
                : new BigDecimal(qty.toString()));
        row.put("amount", amount == null ? null
                : new BigDecimal(amount));
        row.put("note", note);
        return row;
    }

    private static List<Map<String, Object>> corpus() {
        return List.of(
                row("R001 Gạch ốp lát\nmen bóng 60x60\nđóng gói kỹ",
                        "2.5", "1000000", "giao giờ hành chính"),
                row("R002 " + "X".repeat(90), "1", "2000000",
                        "token dài không khoảng trắng ở cột ghi chú "
                                + "Y".repeat(70)),
                row("R003 Tiếng Việt tổ hợp e\u0302\u0301 "
                        + "中文商品 テスト", "3", "3000000",
                        "Unicode: ă â đ ê ô ơ ư á à ả ã ạ"),
                row("R004 Số lớn", "1234567.89", "999999999999",
                        "số lớn không cắt chữ số"),
                row("R005 Null", null, null, null),
                row("R006 Âm", "-1", "-123456789", "=SUM(A1:A9)"));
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

    private static String allText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        List<JRPrintText> texts = new ArrayList<>();
        for (int page = 0; page < print.getPages().size(); page++) {
            collectTexts(print.getPages().get(page).getElements(),
                    texts);
        }
        texts.forEach(text -> out.append(text.getFullText())
                .append('\n'));
        return out.toString();
    }

    private static String unzipText(byte[] zip) throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                byte[] bytes = in.readAllBytes();
                if (entry.getName().endsWith(".xml")) {
                    out.append(new String(bytes,
                            StandardCharsets.UTF_8));
                }
            }
        }
        return out.toString();
    }

    @Test
    void measuredMetricsMatchPrintedQuantityHeader() {
        assertTrue(ReportTextMetrics.realFontAvailable(),
                "DejaVu Sans must be the measured family");
        // Solver measures at the 9pt default table cell font
        // (flow-layout anchor), not the old 10pt base style.
        double width = ReportColumnLayout.textWidthMm("Số lượng", true);
        assertTrue(width > 14 && width < 17,
                "measured bold width: " + width);
        assertEquals(2, ReportColumnLayout.headerLines("Số lượng", 18));
        assertEquals(1, ReportColumnLayout.headerLines("Số lượng", 22));
        // Long token breaks by measured characters, never one line.
        assertTrue(ReportColumnLayout.headerLines(
                "X".repeat(90), 60) >= 3);
        // Money floor from measured representative value.
        double floor = ReportColumnLayout.contentMinMm(
                "Thành tiền", 24, "#,##0",
                ReportColumnLayout.DEFAULT_CELL_PADDING_MM);
        assertTrue(floor >= 19 && floor <= 22, "money floor " + floor);
    }

    @Test
    void rowAndCellDefsReachCompilerAndValidator() throws Exception {
        Map<String, Object> def = definition();
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand detail = (JRDesignBand) ((JRDesignSection) design
                .getDetailSection()).getBandsList().get(0);
        assertEquals(SplitTypeEnum.PREVENT, detail.getSplitType());
        assertTrue(detail.getHeight() >= Math.round(8 * 72.0 / 25.4),
                "detail minHeightMm=8: " + detail.getHeight());
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        assertTrue(header.getHeight() >= Math.round(9 * 72.0 / 25.4),
                "header minHeightMm=9: " + header.getHeight());
        JRDesignTextElement first = (JRDesignTextElement)
                detail.getElements()[0];
        assertEquals(6, first.getLineBox().getLeftPadding(),
                "per-column cell paddingPt wins over table style");

        // Bad row/cell defs fail closed in the validator.
        @SuppressWarnings("unchecked")
        Map<String, Object> table = (Map<String, Object>)
                ((List<Map<String, Object>>) ((Map<String, Object>)
                        ((List<Map<String, Object>>) def.get("bands"))
                                .get(0)).get("elements")).get(0)
                        .get("table");
        table.put("rows", Map.of("detail",
                Map.of("minHeightMm", 99, "splitPolicy", "MAYBE")));
        assertFalse(new ReportDefinitionValidator().validate(def)
                .isEmpty());
    }

    @Test
    void corpusSameRowsAndTotalAcrossFormats() throws Exception {
        Map<String, Object> def = definition();
        List<Map<String, Object>> rows = corpus();
        JasperReportRenderer renderer = new JasperReportRenderer();
        JasperPrint print = renderer.fill(def, rows, Map.of());
        String text = allText(print);
        for (String marker : List.of("R001", "R002", "R003", "R004",
                "R005", "R006")) {
            assertTrue(text.contains(marker), marker + " in " + text);
        }
        assertTrue(text.contains("999.999.999.999"), text);
        assertFalse(text.contains("null"), text);
        assertTrue(text.contains("TỔNG CỘNG"), text);
        // No printed element escapes the page.
        for (int page = 0; page < print.getPages().size(); page++) {
            for (JRPrintElement element
                    : print.getPages().get(page).getElements()) {
                assertTrue(element.getX() >= 0
                        && element.getX() + element.getWidth()
                                <= print.getPageWidth() + 1,
                        "element inside page: " + element.getX()
                                + "+" + element.getWidth());
                assertTrue(element.getY() >= 0
                        && element.getY() + element.getHeight()
                                <= print.getPageHeight() + 1,
                        "element inside page height");
            }
        }

        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        PdfReader reader = new PdfReader(pdf);
        StringBuilder pdfText = new StringBuilder();
        for (int page = 1; page <= reader.getNumberOfPages(); page++) {
            pdfText.append(new PdfTextExtractor(reader)
                    .getTextFromPage(page));
        }
        for (String marker : List.of("R001", "R004", "R006")) {
            assertTrue(pdfText.toString().contains(marker),
                    marker + " in pdf");
        }

        String xlsx = unzipText(renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.XLSX));
        assertFalse(xlsx.contains("<f>"), "no live Excel formula");
        assertTrue(xlsx.contains("R004"), "xlsx row set");
        assertTrue(xlsx.contains("9.99999999999E11")
                || xlsx.contains("999999999999"),
                "xlsx big amount numeric: " + xlsx.length());

        String docx = unzipText(renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.DOCX));
        assertTrue(docx.contains("R001") && docx.contains("R006"),
                "docx row set");
        assertTrue(docx.contains("999.999.999.999"), "docx big amount");
    }

    @Test
    void thousandRowsKeepEveryMarkerHeaderAndTotal() throws Exception {
        Map<String, Object> def = definition();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 1000; i++) {
            rows.add(row("Hàng " + i, 1, "1000",
                    i % 97 == 0 ? "ghi chú\nhai dòng " + i : "ok"));
        }
        JasperPrint print = new JasperReportRenderer().fill(def, rows,
                Map.of());
        int pages = print.getPages().size();
        assertTrue(pages >= 15, "pages " + pages);
        String text = allText(print);
        for (int i : new int[]{1, 97, 500, 999, 1000}) {
            assertTrue(text.contains("Hàng " + i), "row " + i);
        }
        long headers = text.lines()
                .filter(line -> line.contains("Số lượng")).count();
        assertTrue(headers >= pages,
                "header repeats: " + headers + "/" + pages);
        assertTrue(text.contains("1.000.000"), "grand total");
    }

    @Test
    void masterDetailFixtureQuantityColumnGeometry()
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
        // Direct-compile structural oracle (synthetic
        // __colhdr group, detail cell edges) is flatten
        // lowering; absent would compile as NATIVE.
        stampFlatten(def);
        JasperDesign design = new JasperDesignCompiler().compile(def);
        // Master-detail band flow (retest 2026-12-25, split
        // 2026-12-26): the column header sits under the authored
        // group header (Khach hang), not in the page header above
        // it, in a synthetic innermost group so it repeats on
        // continuation pages without reprinting the customer
        // block.
        JRDesignBand header = (JRDesignBand) ((JRDesignSection) design
                .getGroupsMap().get("__colhdr_byDoc")
                .getGroupHeaderSection())
                .getBandsList().get(0);
        JRDesignBand detail = (JRDesignBand) ((JRDesignSection) design
                .getDetailSection()).getBandsList().get(0);
        // The quantity header cell shares its edge with the
        // quantity detail cell (second column): content cannot
        // land in the wrong cell.
        net.sf.jasperreports.engine.JRElement qtyDetail =
                detail.getElements()[1];
        boolean qtyHeaderAligned = false;
        for (net.sf.jasperreports.engine.JRElement element
                : header.getElements()) {
            if (element.getX() == qtyDetail.getX()
                    && element.getWidth() == qtyDetail.getWidth()) {
                qtyHeaderAligned = true;
            }
        }
        assertTrue(qtyHeaderAligned,
                "qty header edge = qty detail edge");
    }
}
