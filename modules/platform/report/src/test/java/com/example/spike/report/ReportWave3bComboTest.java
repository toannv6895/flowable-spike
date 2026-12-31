package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/** B6 pairwise/3-wise slice: money {tie+,tie-,exact} x
 *  {PDF,CSV,TEXT,XLSX} = 12 cells + break {PAGE_BREAK,
 *  band breakBefore} x {PDF,CSV} = 4 cells. Denominator 16. */
class ReportWave3bComboTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> moneyDef() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "wave3b-combo");
        def.put("name", "Combo");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sales", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "name", "label", "Tên",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tiền",
                                "type", "MONEY"))));
        Map<String, Object> colName = new LinkedHashMap<>(Map.of(
                "key", "name", "label", "Tên", "width", mm(60),
                "expression", Map.of("kind", "FIELD", "ref", "name")));
        Map<String, Object> colAmt = new LinkedHashMap<>(Map.of(
                "key", "amount", "label", "Tiền", "width", mm(60),
                "align", "RIGHT", "format", "#,##0.##",
                "expression", Map.of("kind", "FIELD", "ref", "amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("columns", List.of(colName, colAmt));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "t1"); tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0)); tableEl.put("y", mm(0));
        tableEl.put("width", mm(186)); tableEl.put("height", mm(30));
        tableEl.put("table", table);
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(32),
                "elements", List.of(tableEl))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("name", "TIEPOS", "amount",
                        new BigDecimal("0.005")),
                Map.of("name", "TIENEG", "amount",
                        new BigDecimal("-0.005")),
                Map.of("name", "EXACT", "amount",
                        new BigDecimal("1234.5")));
    }

    private static String pdfText(byte[] pdf) throws Exception {
        PdfReader r = new PdfReader(pdf);
        PdfTextExtractor ex = new PdfTextExtractor(r);
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= r.getNumberOfPages(); i++) {
            sb.append(ex.getTextFromPage(i));
        }
        return sb.toString();
    }

    @Test
    void moneyFormatCells() throws Exception {
        var renderer = new JasperReportRenderer();
        // HALF_UP oracle vi-VN: 0,01 / -0,01 / 1.234,5
        for (var format : List.of(JasperReportRenderer.Format.PDF,
                JasperReportRenderer.Format.CSV,
                JasperReportRenderer.Format.TEXT)) {
            byte[] out = renderer.render(moneyDef(), rows(), Map.of(),
                    format);
            String text = format == JasperReportRenderer.Format.PDF
                    ? pdfText(out)
                    : new String(out, StandardCharsets.UTF_8);
            System.out.println("CELL money x " + format + " :: "
                    + text.replaceAll("\\s+", " "));
            assertTrue(text.contains("0,01"),
                    format + " tie+ HALF_UP 0,01 in: " + text);
            assertTrue(text.contains("-0,01")
                    || text.contains("−0,01"),
                    format + " tie- HALF_UP -0,01 in: " + text);
            assertTrue(text.contains("1.234,5"),
                    format + " exact in: " + text);
        }
        byte[] xlsx = renderer.render(moneyDef(), rows(), Map.of(),
                JasperReportRenderer.Format.XLSX);
        try (var wb = WorkbookFactory.create(
                new ByteArrayInputStream(xlsx))) {
            var sheet = wb.getSheetAt(0);
            StringBuilder seen = new StringBuilder();
            sheet.forEach(row -> row.forEach(c ->
                    seen.append(c).append(" | ")));
            System.out.println("CELL money x XLSX :: " + seen);
            // Numeric cells: tie must not silently become 0.
            boolean tieKept = seen.toString().contains("0.01")
                    || seen.toString().contains("0.005");
            assertTrue(tieKept, "XLSX tie numeric kept: " + seen);
        }
    }

    @Test
    void breakFormatCells() throws Exception {
        var renderer = new JasperReportRenderer();
        Map<String, Object> def = moneyDef();
        // band breakBefore on a summary band after detail table
        @SuppressWarnings("unchecked")
        var bands = new java.util.ArrayList<>(
                (List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("key", "summary"); summary.put("type", "SUMMARY");
        summary.put("height", mm(10));
        summary.put("breakBefore", true);
        Map<String, Object> textEl = new LinkedHashMap<>();
        textEl.put("key", "tail"); textEl.put("type", "TEXT");
        textEl.put("x", mm(0)); textEl.put("y", mm(0));
        textEl.put("width", mm(100)); textEl.put("height", mm(7));
        textEl.put("text", "TRANG-HAI");
        summary.put("elements", List.of(textEl));
        bands.add(summary);
        def.put("bands", bands);
        var print = renderer.fill(def, rows(), Map.of());
        print.getPages().forEach(pg -> pg.getElements().forEach(e -> {
            if (e instanceof net.sf.jasperreports.engine.JRPrintText tx) {
            }
        }));
        byte[] pdf = renderer.render(def, rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        int pages = new PdfReader(pdf).getNumberOfPages();
        System.out.println("CELL breakBefore x PDF pages=" + pages + " text=" + pdfText(pdf).replaceAll("\s+"," "));
        assertTrue(pages >= 2, "band breakBefore honoured in PDF");
        String csv = new String(renderer.render(def, rows(), Map.of(),
                JasperReportRenderer.Format.CSV), StandardCharsets.UTF_8);
        System.out.println("CELL breakBefore x CSV :: "
                + csv.replaceAll("\\s+", " "));
        assertTrue(csv.contains("TIEPOS"), "CSV rows present");
        // PAGE_BREAK element cell: title text, break, table.
        Map<String, Object> def2 = moneyDef();
        @SuppressWarnings("unchecked")
        var bands2 = new java.util.ArrayList<>(
                (List<Map<String, Object>>) def2.get("bands"));
        Map<String, Object> title = new LinkedHashMap<>();
        title.put("key", "title"); title.put("type", "TITLE");
        title.put("height", mm(20));
        Map<String, Object> head = new LinkedHashMap<>(textEl);
        head.put("key", "head"); head.put("text", "TRANG-MOT");
        Map<String, Object> brk = new LinkedHashMap<>();
        brk.put("key", "brk"); brk.put("type", "PAGE_BREAK");
        brk.put("x", mm(0)); brk.put("y", mm(10));
        brk.put("width", mm(186)); brk.put("height", mm(2));
        title.put("elements", List.of(head, brk));
        bands2.add(0, title);
        def2.put("bands", bands2);
        byte[] pdf2 = renderer.render(def2, rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        int pages2 = new PdfReader(pdf2).getNumberOfPages();
        System.out.println("CELL pageBreak x PDF pages=" + pages2);
        assertTrue(pages2 >= 2, "PAGE_BREAK element honoured");
        String csv2 = new String(renderer.render(def2, rows(),
                Map.of(), JasperReportRenderer.Format.CSV),
                StandardCharsets.UTF_8);
        System.out.println("CELL pageBreak x CSV :: "
                + csv2.replaceAll("\s+", " "));
        assertTrue(csv2.contains("TIEPOS"), "CSV rows present");
    }
}
