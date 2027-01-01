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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportGroupMerge;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Multilevel group display (2026-12-26): MERGE_ROWS at more than
 * one level and mixed with MASTER_DETAIL. Segment geometry: a
 * merge segment spans one innermost run, breaks at inner
 * Cộng/Ghi chú and at page breaks, and reprints as a
 * "(tiếp)" continuation; Cộng before Ghi chú, inner closing
 * before outer, same geometry in PDF/XLSX/DOCX.
 */
class ReportGroupMergeMultilevelTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", fld(key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(w));
        element.put("height", mm(h));
        element.putAll(extra);
        return element;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double height,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        if (groupKey != null) {
            band.put("groupKey", groupKey);
        }
        band.put("height", mm(height));
        band.put("elements", elements);
        return band;
    }

    private static Map<String, Object> group(String key, String field,
            String mode) {
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", key);
        group.put("field", field);
        group.put("displayMode", mode);
        if ("MERGE_ROWS".equals(mode)) {
            group.put("mergeColumnKeys", List.of(field));
        }
        group.put("pageBreakPolicy", "CONTINUOUS");
        return group;
    }

    /** customer (level 0) x itemName (level 1), modes parameterised. */
    private static Map<String, Object> def(String customerMode,
            String itemMode) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "gom-da-cap");
        def.put("name", "gom-da-cap");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "sale_line",
                "maxRows", 100000,
                "fields", List.of(
                        Map.of("key", "customer", "label", "Khách hàng",
                                "type", "STRING"),
                        Map.of("key", "itemName", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "itemCode", "label", "Mã hàng",
                                "type", "STRING"),
                        Map.of("key", "qty", "label", "Số lượng",
                                "type", "NUMBER"),
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY"),
                        Map.of("key", "note", "label", "Ghi chú dòng",
                                "type", "STRING"))));
        def.put("groups", List.of(
                group("byCustomer", "customer", customerMode),
                group("byItem", "itemName", itemMode)));
        Map<String, Object> amount = col("amount", "Thành tiền", 30,
                Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", Map.of("kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(fld("amount"))),
                        "groupFooterExpression", Map.of(
                                "kind", "FUNCTION", "function", "SUM",
                                "args", List.of(fld("amount")))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 3, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", 3, "align", "RIGHT"));
        table.put("columns", List.of(
                col("customer", "Khách hàng", 45, Map.of()),
                col("itemName", "Tên hàng", 45, Map.of()),
                col("itemCode", "Mã hàng", 20, Map.of()),
                col("qty", "Số lượng", 16, Map.of("align", "RIGHT",
                        "format", "#,##0.##")),
                amount,
                col("note", "Ghi chú dòng", 30, Map.of())));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        List<Map<String, Object>> bands = new ArrayList<>();
        bands.add(band("title", "TITLE", null, 10, List.of(
                el("doc", "TEXT", 0, 0, 186, 7, Map.of(
                        "text", "BẢNG KÊ THEO KHÁCH VÀ TÊN HÀNG")))));
        if ("MASTER_DETAIL".equals(customerMode)) {
            bands.add(band("ghc", "GROUP_HEADER", "byCustomer", 8,
                    List.of(el("mc", "TEXT", 0, 0, 186, 7, Map.of(
                            "text", "Khách hàng: {{customer}}")))));
        }
        if ("MASTER_DETAIL".equals(itemMode)) {
            bands.add(band("ghi", "GROUP_HEADER", "byItem", 8,
                    List.of(el("mi", "TEXT", 0, 0, 186, 7, Map.of(
                            "text", "Tên hàng: {{itemName}}")))));
        }
        bands.add(band("detail", "DETAIL", null, 6,
                List.of(tableEl)));
        bands.add(band("gfi", "GROUP_FOOTER", "byItem", 7, List.of(
                el("ni", "TEXT", 0, 0, 186, 6, Map.of(
                        "text", "Ghi chú hàng: {{itemName}}")))));
        bands.add(band("gfc", "GROUP_FOOTER", "byCustomer", 7,
                List.of(el("nc", "TEXT", 0, 0, 186, 6, Map.of(
                        "text", "Ghi chú khách: {{customer}}")))));
        bands.add(band("pf", "PAGE_FOOTER", null, 8, List.of(
                el("pn", "PAGE_NUMBER", 150, 0, 36, 6, Map.of()))));
        def.put("bands", bands);
        return def;
    }

    private static Map<String, Object> row(String customer,
            String item, String code, String amount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("customer", customer);
        row.put("itemName", item);
        row.put("itemCode", code);
        row.put("qty", new BigDecimal("1"));
        row.put("amount",
                amount == null ? null : new BigDecimal(amount));
        row.put("note", null);
        return row;
    }

    /** Unsorted, same item under two customers, null/blank, long. */
    private static List<Map<String, Object>> uglyRows() {
        return List.of(
                row("Công ty Ánh Dương", "Xi măng PCB40", "XM-01",
                        "100000"),
                row("Hộ kinh doanh Bảy", "Xi măng PCB40", "XM-09",
                        "400000"),
                row("Công ty Ánh Dương", "Thép cây D10", "TH-01",
                        "300000"),
                row(null, null, "XX-01", "10000"),
                row("Công ty Ánh Dương", "Xi măng PCB40", "XM-02",
                        "200000"),
                row("Công ty Ánh Dương", "Thép cây D10", "TH-02",
                        null),
                row(null, null, "XX-02", "20000"),
                row("  ", "Gạch ống 4 lỗ", "GA-01", "50000"),
                row("Công ty Cổ phần Thương mại và Dịch vụ "
                        + "Xuất nhập khẩu Phương Nam — chi nhánh "
                        + "miền Trung",
                        "Máy in nhãn siêu dài không ngắt được "
                        + "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789",
                        "MI-01", "987653333345679"));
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

    private static List<JRPrintText> texts(JasperPrint print) {
        List<JRPrintText> out = new ArrayList<>();
        for (int p = 0; p < print.getPages().size(); p++) {
            collectTexts(print.getPages().get(p).getElements(),
                    out);
        }
        return out;
    }

    private static List<JRPrintText> textsOfPage(
            net.sf.jasperreports.engine.JRPrintPage page) {
        List<JRPrintText> out = new ArrayList<>();
        collectTexts(page.getElements(), out);
        return out;
    }

    private static List<JRPrintText> anchors(JasperPrint print,
            String column) {
        return texts(print).stream()
                .filter(t -> t.getKey() != null && t.getKey()
                        .startsWith("merge:" + column + ":"))
                .toList();
    }

    private static String pdfText(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(
                new ByteArrayInputStream(pdf));
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            out.append(extractor.getTextFromPage(i)).append('\n');
        }
        reader.close();
        return out.toString();
    }

    private static Map<String, String> zipXml(byte[] zip)
            throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.getName().endsWith(".xml")) {
                    out.put(entry.getName(), new String(
                            in.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        return out;
    }

    private static void evidence(String name, byte[] bytes)
            throws Exception {
        String dir = System.getenv("REPORT_EVIDENCE_DIR");
        if (dir == null || dir.isBlank()) {
            return;
        }
        Path path = Path.of(dir, name);
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }

    @Test
    void validatorAcceptsMultilevelAndMixedModes() {
        for (String[] modes : List.of(
                new String[] {"MERGE_ROWS", "MERGE_ROWS"},
                new String[] {"MASTER_DETAIL", "MERGE_ROWS"},
                new String[] {"MERGE_ROWS", "MASTER_DETAIL"})) {
            Map<String, Object> def = def(modes[0], modes[1]);
            assertEquals(List.of(),
                    validator.validate(def).stream()
                            .map(e -> e.code()).toList(),
                    () -> modes[0] + "+" + modes[1] + " "
                            + validator.validate(def));
        }
    }

    @Test
    void annotateRowsSegmentsAreAncestorAware() {
        Map<String, Object> def = def("MERGE_ROWS", "MERGE_ROWS");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : ReportGroupMerge
                .sortedRows(def, uglyRows())) {
            rows.add(new LinkedHashMap<>(row));
        }
        ReportGroupMerge.annotateRows(def, rows, false);
        List<String> codes = rows.stream()
                .map(r -> String.valueOf(r.get("itemCode"))).toList();
        // vi-VN collation (C2): Anh Duong before Co phan.
        assertEquals(List.of("XX-01", "XX-02", "GA-01", "TH-01",
                "TH-02", "XM-01", "XM-02", "MI-01", "XM-09"), codes);
        java.util.function.Function<Integer, Map<?, ?>> mergeAt =
                i -> (Map<?, ?>) rows.get(i).get("__merge");
        // S7: null customer rows merge into one placeholder
        // segment (span 2 at the anchor, hidden after).
        Map<?, ?> nullCustomer = (Map<?, ?>) mergeAt.apply(0)
                .get("customer");
        assertEquals(2, nullCustomer.get("rowSpan"));
        assertEquals(Boolean.FALSE,
                nullCustomer.get("continuation"));
        // Ánh Dương: Thép segment then Xi măng continuation.
        Map<?, ?> first = (Map<?, ?>) mergeAt.apply(3).get("customer");
        Map<?, ?> second = (Map<?, ?>) mergeAt.apply(5).get("customer");
        assertEquals(2, first.get("rowSpan"));
        assertEquals(Boolean.FALSE, first.get("continuation"));
        assertEquals(2, second.get("rowSpan"));
        assertEquals(Boolean.TRUE, second.get("continuation"));
        // Same item under Bảy is a fresh item anchor.
        Map<?, ?> itemBay = (Map<?, ?>) mergeAt.apply(8)
                .get("itemName");
        assertEquals(1, itemBay.get("rowSpan"));
        assertEquals(Boolean.FALSE, itemBay.get("continuation"));
    }

    @Test
    void mergeMergeAnchorsContinuationAndClosingOrder()
            throws Exception {
        JasperPrint print = renderer.fill(
                def("MERGE_ROWS", "MERGE_ROWS"), uglyRows(),
                Map.of());
        List<JRPrintText> customer = anchors(print, "customer");
        List<JRPrintText> item = anchors(print, "itemName");
        assertEquals(6, customer.size(), () -> customer.stream()
                .map(JRPrintText::getFullText).toList().toString());
        assertEquals(6, item.size(), () -> item.stream()
                .map(JRPrintText::getFullText).toList().toString());
        assertEquals(1, customer.stream().filter(t -> t.getFullText()
                .equals("Công ty Ánh Dương (tiếp)")).count(),
                () -> customer.stream()
                        .map(JRPrintText::getFullText).toList()
                        .toString());
        assertEquals(2, item.stream().filter(t -> t.getFullText()
                .equals("Xi măng PCB40")).count(),
                "same item under two customers anchors twice");
        assertEquals(2, customer.stream().filter(t -> t.getFullText()
                .equals("(Không có giá trị)")).count(),
                "S7 placeholder anchors: one per inner segment");
        int detailHeight = texts(print).stream()
                .filter(t -> "detail:itemCode".equals(t.getKey()))
                .mapToInt(JRPrintText::getHeight).min().orElse(0);
        JRPrintText anhDuong = customer.stream().filter(t ->
                t.getFullText().equals("Công ty Ánh Dương"))
                .findFirst().orElseThrow();
        assertTrue(anhDuong.getHeight() >= detailHeight * 2 - 2,
                "segment rowspan over one item run: "
                        + anhDuong.getHeight() + " vs " + detailHeight);
        assertTrue(anhDuong.getHeight() < detailHeight * 4,
                "segment must not cross the inner Cộng");
        // Closing order by y: inner Cộng, inner Ghi chú, inner
        // Cộng, inner Ghi chú, outer Cộng, outer Ghi chú.
        List<String> closing = new ArrayList<>();
        for (var page : print.getPages()) {
            textsOfPage(page).stream()
                    .filter(t -> t.getFullText().startsWith("Cộng ")
                            || t.getFullText()
                                    .startsWith("Ghi chú hàng:")
                            || t.getFullText()
                                    .startsWith("Ghi chú khách:"))
                    .sorted(java.util.Comparator.comparingInt(
                            JRPrintText::getY))
                    .forEach(t -> closing.add(
                            t.getFullText().startsWith("Cộng")
                                    ? "Cộng" : "Ghi chú"));
        }
        for (int i = 0; i + 1 < closing.size(); i++) {
            if (closing.get(i).equals("Ghi chú")) {
                assertEquals("Cộng", closing.get(i - 1),
                        "Cộng strictly before Ghi chú: " + closing);
            }
        }
        String all = texts(print).stream()
                .map(JRPrintText::getFullText)
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(all.contains("Cộng Thép cây D10"), all);
        assertTrue(all.contains("Cộng Công ty Ánh Dương"), all);
        // Ánh Dương total 100+200+300+0 = 600.000; grand includes
        // the huge line.
        assertTrue(all.contains("600.000"), all);
        assertTrue(all.contains("987.653.334.425.679"), all);
    }

    @Test
    void mixedModesRender() throws Exception {
        JasperPrint masterMerge = renderer.fill(
                def("MASTER_DETAIL", "MERGE_ROWS"), uglyRows(),
                Map.of());
        assertEquals(6, anchors(masterMerge, "itemName").size());
        String allA = texts(masterMerge).stream()
                .map(JRPrintText::getFullText)
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(allA.contains("Khách hàng: Công ty Ánh Dương"),
                allA);

        JasperPrint mergeMaster = renderer.fill(
                def("MERGE_ROWS", "MASTER_DETAIL"), uglyRows(),
                Map.of());
        List<JRPrintText> customer = anchors(mergeMaster,
                "customer");
        assertEquals(6, customer.size(), () -> customer.stream()
                .map(JRPrintText::getFullText).toList().toString());
        assertEquals(1, customer.stream().filter(t -> t.getFullText()
                .equals("Công ty Ánh Dương (tiếp)")).count());
        String allB = texts(mergeMaster).stream()
                .map(JRPrintText::getFullText)
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(allB.contains("Tên hàng: Xi măng PCB40"), allB);
    }

    @Test
    void pdfXlsxDocxParseBackMultilevel() throws Exception {
        Map<String, Object> def = def("MERGE_ROWS", "MERGE_ROWS");
        byte[] pdf = renderer.render(def, uglyRows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        byte[] xlsx = renderer.render(def, uglyRows(), Map.of(),
                JasperReportRenderer.Format.XLSX);
        byte[] docx = renderer.render(def, uglyRows(), Map.of(),
                JasperReportRenderer.Format.DOCX);
        evidence("merge-multilevel.pdf", pdf);
        evidence("merge-multilevel.xlsx", xlsx);
        evidence("merge-multilevel.docx", docx);
        String pdfText = pdfText(pdf);
        assertTrue(pdfText.contains("Công ty Ánh Dương (tiếp)"),
                pdfText);
        assertTrue(pdfText.contains("600.000"), pdfText);
        assertTrue(pdfText.contains("TỔNG CỘNG"), pdfText);

        Map<String, String> xlsxXml = zipXml(xlsx);
        String shared = xlsxXml.getOrDefault(
                "xl/sharedStrings.xml", "");
        String sheet = xlsxXml.entrySet().stream()
                .filter(e -> e.getKey().startsWith("xl/worksheets/"))
                .map(Map.Entry::getValue).findFirst().orElse("");
        assertTrue(shared.contains("Công ty Ánh Dương (tiếp)"),
                shared);
        Matcher merges = Pattern.compile(
                "<mergeCell ref=\"([A-Z]+)(\\d+):([A-Z]+)(\\d+)\"/>")
                .matcher(sheet);
        int vertical = 0;
        while (merges.find()) {
            if (merges.group(1).equals(merges.group(3))
                    && Integer.parseInt(merges.group(4))
                            > Integer.parseInt(merges.group(2))) {
                vertical++;
            }
        }
        assertTrue(vertical >= 4,
                "customer+item segments merge vertically: "
                        + vertical + " " + sheet);
        assertFalse(sheet.contains("<f>"), "no live formula");

        String docxXml = zipXml(docx).getOrDefault(
                "word/document.xml", "");
        assertTrue(docxXml.contains("Công ty Ánh Dương (tiếp)"),
                "docx continuation");
        assertTrue(docxXml.contains("vMerge"), "docx vMerge");
        assertTrue(docxXml.contains("600.000")
                || docxXml.contains("600000"), "docx subtotal");
    }

    @Test
    void multilevelGroupCrossingPageContinuesBothLevels()
            throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 70; i++) {
            rows.add(row("Khách qua trang", "Hàng qua trang",
                    "QT-" + i, "1000"));
        }
        for (int i = 1; i <= 3; i++) {
            rows.add(row("Khách qua trang", "Hàng cuối",
                    "CUOI-" + i, "2000"));
        }
        JasperPrint print = renderer.fill(
                def("MERGE_ROWS", "MERGE_ROWS"), rows, Map.of());
        assertTrue(print.getPages().size() >= 2,
                "pages=" + print.getPages().size());
        List<JRPrintText> customer = anchors(print, "customer");
        List<JRPrintText> item = anchors(print, "itemName");
        assertTrue(customer.stream().anyMatch(t -> t.getFullText()
                .equals("Khách qua trang (tiếp)")),
                () -> customer.stream()
                        .map(JRPrintText::getFullText).toList()
                        .toString());
        assertTrue(item.stream().anyMatch(t -> t.getFullText()
                .equals("Hàng qua trang (tiếp)")),
                () -> item.stream().map(JRPrintText::getFullText)
                        .toList().toString());
        // Column header repeats on every page.
        for (var page : print.getPages()) {
            assertTrue(textsOfPage(page).stream().anyMatch(t ->
                    t.getKey() != null
                            && t.getKey().startsWith("thead:")),
                    "repeated column header");
        }
        String all = texts(print).stream()
                .map(JRPrintText::getFullText)
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(all.contains("Cộng Hàng qua trang"), all);
        // One outermost group beside the grand total: its Cộng
        // would duplicate TỔNG CỘNG, so only Ghi chú khách shows.
        assertFalse(all.contains("Cộng Khách qua trang"), all);
        assertTrue(all.contains("Ghi chú khách: Khách qua trang"),
                all);
        assertTrue(all.contains("76.000"), all);
    }
}
