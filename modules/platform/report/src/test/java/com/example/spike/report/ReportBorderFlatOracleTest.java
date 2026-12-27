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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRLineBox;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Slice C border / flat-table oracle (2026-12-27).
 *
 * <p>Provenance: fixture/API oracle only. The definition below is
 * hand-built in the test (invoice shape: STT + uncovered leaves +
 * columnGroups span "Tiền thuế GTGT" over Thuế suất/Tiền thuế +
 * footer label span + totals); it proves compiler/renderer/export
 * geometry and borders, not the designer E2E path, which is
 * verified separately. The same definition is lowered by all
 * three engines (FLATTEN / NATIVE / DYNAMICJASPER).
 *
 * <p>Invariants: header rectangle tiled with no holes (uncovered
 * leaves and STT span the group row), span does not swallow the
 * child divider below it, adjacent leaf dividers present, footer
 * label span + blank cells + totals tile one row, and a flat
 * (no customer group) 120-row table keeps row order/totals and
 * header placement under REPEAT / FIRST / NONE on every engine,
 * with PDF/XLSX/DOCX parse-back (merged-region borders, DOCX
 * tcBorders/gridSpan/vMerge).
 */
class ReportBorderFlatOracleTest {

    private static final List<String> ENGINES = List.of(
            "FLATTEN", "NATIVE", "DYNAMICJASPER");
    private static final List<String> HEADER_LABELS = List.of(
            "STT", "Mã dòng", "Tên hàng hoá dịch vụ", "Số lượng",
            "Đơn giá", "Thành tiền", "Tiền thuế GTGT", "Thuế suất",
            "Tiền thuế", "Ghi chú");
    private static final String TOTAL_AMOUNT = "14.520.000";
    private static final String TOTAL_TAX = "1.452.000";

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    // ---------- fixture (oracle only, see class javadoc) ----------

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> sum(String ref) {
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(fld(ref)));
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

    private static Map<String, Object> invoiceDef(String engine,
            String headerMode) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "border-flat-invoice");
        def.put("name", "border-flat-invoice");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "invoice_line");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                Map.of("key", "rowId", "label", "Mã dòng",
                        "type", "STRING"),
                Map.of("key", "itemName", "label", "Tên hàng",
                        "type", "STRING"),
                Map.of("key", "qty", "label", "Số lượng",
                        "type", "NUMBER"),
                Map.of("key", "unitPrice", "label", "Đơn giá",
                        "type", "MONEY"),
                Map.of("key", "amount", "label", "Thành tiền",
                        "type", "MONEY"),
                Map.of("key", "taxRate", "label", "Thuế suất",
                        "type", "NUMBER"),
                Map.of("key", "taxAmount", "label", "Tiền thuế",
                        "type", "MONEY"),
                Map.of("key", "note", "label", "Ghi chú",
                        "type", "STRING")));
        def.put("dataset", dataset);
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", engine);
        table.put("headerMode", headerMode);
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 3, "align", "RIGHT"));
        table.put("rowNumber", Map.of("enabled", true,
                "scope", "REPORT", "label", "STT", "widthMm", 10));
        table.put("columnGroups", List.of(Map.of(
                "key", "vat", "label", "Tiền thuế GTGT",
                "children", List.of("taxRate", "taxAmount"))));
        table.put("columns", List.of(
                col("rowId", "Mã dòng", 18, Map.of()),
                col("itemName", "Tên hàng hoá dịch vụ", 42,
                        Map.of()),
                col("qty", "Số lượng", 14,
                        Map.of("align", "RIGHT",
                                "format", "#,##0.##")),
                col("unitPrice", "Đơn giá", 24,
                        Map.of("align", "RIGHT",
                                "format", "#,##0")),
                col("amount", "Thành tiền", 26,
                        Map.of("align", "RIGHT", "format", "#,##0",
                                "footerExpression",
                                sum("amount"))),
                col("taxRate", "Thuế suất", 16,
                        Map.of("align", "RIGHT",
                                "format", "#,##0")),
                col("taxAmount", "Tiền thuế", 22,
                        Map.of("align", "RIGHT", "format", "#,##0",
                                "footerExpression",
                                sum("taxAmount"))),
                col("note", "Ghi chú", 14, Map.of())));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "lines");
        tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0));
        tableEl.put("y", mm(0));
        tableEl.put("width", mm(186));
        tableEl.put("height", mm(6));
        tableEl.put("table", table);
        Map<String, Object> titleEl = new LinkedHashMap<>();
        titleEl.put("key", "doc");
        titleEl.put("type", "TEXT");
        titleEl.put("x", mm(0));
        titleEl.put("y", mm(0));
        titleEl.put("width", mm(186));
        titleEl.put("height", mm(7));
        titleEl.put("text", "BẢNG KÊ HOÁ ĐƠN");
        Map<String, Object> title = new LinkedHashMap<>();
        title.put("key", "title");
        title.put("type", "TITLE");
        title.put("height", mm(9));
        title.put("elements", List.of(titleEl));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", "detail");
        detail.put("type", "DETAIL");
        detail.put("height", mm(6));
        detail.put("elements", List.of(tableEl));
        def.put("bands", List.of(title, detail));
        return def;
    }

    private static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("rowId", String.format("HD-%03d", i));
            row.put("itemName", "Hàng hoá " + i);
            row.put("qty", new BigDecimal(2));
            row.put("unitPrice", new BigDecimal(1000L * i));
            row.put("amount", new BigDecimal(2000L * i));
            row.put("taxRate", new BigDecimal(10));
            row.put("taxAmount", new BigDecimal(200L * i));
            row.put("note", "ghi " + i);
            rows.add(row);
        }
        return rows;
    }

    // ---------- print inspection ----------

    private record Placed(String text, String key, int page, int x,
            int y, int width, int height, float top, float bottom,
            float left, float right) {
        int rightEdge() {
            return x + width;
        }

        int bottomEdge() {
            return y + height;
        }
    }

    private static float pen(Float width) {
        return width == null ? 0f : width;
    }

    private static void collect(List<JRPrintElement> elements,
            int ox, int oy, int page, List<Placed> out) {
        for (JRPrintElement element : elements) {
            int x = ox + element.getX();
            int y = oy + element.getY();
            if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), x, y, page, out);
            } else if (element instanceof JRPrintText text) {
                JRLineBox box = text.getLineBox();
                out.add(new Placed(
                        text.getFullText() == null ? ""
                                : text.getFullText().strip(),
                        text.getKey(), page, x, y,
                        element.getWidth(), element.getHeight(),
                        box == null ? 0
                                : pen(box.getTopPen()
                                        .getLineWidth()),
                        box == null ? 0
                                : pen(box.getBottomPen()
                                        .getLineWidth()),
                        box == null ? 0
                                : pen(box.getLeftPen()
                                        .getLineWidth()),
                        box == null ? 0
                                : pen(box.getRightPen()
                                        .getLineWidth())));
            }
        }
    }

    private static List<Placed> placed(JasperPrint print) {
        List<Placed> out = new ArrayList<>();
        for (int p = 0; p < print.getPages().size(); p++) {
            collect(print.getPages().get(p).getElements(), 0, 0,
                    p + 1, out);
        }
        return out;
    }

    private static Placed byText(List<Placed> cells, String text,
            int page) {
        return cells.stream()
                .filter(c -> c.page() == page
                        && c.text().equals(text))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "missing cell [" + text + "] page " + page
                                + " in " + cells));
    }

    private static void assertAllPens(String engine, Placed cell) {
        assertTrue(cell.top() > 0 && cell.bottom() > 0
                && cell.left() > 0 && cell.right() > 0,
                engine + " cell borders " + cell);
    }

    /** Cells tile their bounding rectangle: no overlap, no hole. */
    private static void assertTiled(String engine, String what,
            List<Placed> cells) {
        int minX = cells.stream().mapToInt(Placed::x).min()
                .orElse(0);
        int maxX = cells.stream().mapToInt(Placed::rightEdge)
                .max().orElse(0);
        int minY = cells.stream().mapToInt(Placed::y).min()
                .orElse(0);
        int maxY = cells.stream().mapToInt(Placed::bottomEdge)
                .max().orElse(0);
        long area = cells.stream()
                .mapToLong(c -> (long) c.width() * c.height())
                .sum();
        long rect = (long) (maxX - minX) * (maxY - minY);
        assertTrue(Math.abs(area - rect) <= 2L * (maxX - minX),
                engine + " " + what + " tiled area=" + area
                        + " rect=" + rect + " cells=" + cells);
        for (int i = 0; i < cells.size(); i++) {
            for (int j = i + 1; j < cells.size(); j++) {
                Placed a = cells.get(i);
                Placed b = cells.get(j);
                int overlapX = Math.min(a.rightEdge(),
                        b.rightEdge()) - Math.max(a.x(), b.x());
                int overlapY = Math.min(a.bottomEdge(),
                        b.bottomEdge()) - Math.max(a.y(), b.y());
                assertTrue(overlapX <= 1 || overlapY <= 1,
                        engine + " " + what + " overlap " + a
                                + " / " + b);
            }
        }
    }

    private static List<Placed> headerCells(List<Placed> cells,
            int page) {
        List<Placed> out = new ArrayList<>();
        for (String label : HEADER_LABELS) {
            out.add(byText(cells, label, page));
        }
        return out;
    }

    private static void assertHeaderGeometry(String engine,
            List<Placed> cells, int page) {
        List<Placed> header = headerCells(cells, page);
        assertTiled(engine, "header page " + page, header);
        int top = header.stream().mapToInt(Placed::y).min()
                .orElse(0);
        int bottom = header.stream()
                .mapToInt(Placed::bottomEdge).max().orElse(0);
        // STT + uncovered leaves span the whole header rectangle.
        for (String label : List.of("STT", "Mã dòng",
                "Tên hàng hoá dịch vụ", "Số lượng", "Đơn giá",
                "Thành tiền", "Ghi chú")) {
            Placed cell = byText(cells, label, page);
            assertEquals(top, cell.y(),
                    engine + " uncovered top " + label);
            assertEquals(bottom, cell.bottomEdge(),
                    engine + " uncovered bottom " + label);
        }
        Placed span = byText(cells, "Tiền thuế GTGT", page);
        Placed taxRate = byText(cells, "Thuế suất", page);
        Placed taxAmount = byText(cells, "Tiền thuế", page);
        assertEquals(top, span.y(), engine + " span top");
        assertEquals(span.bottomEdge(), taxRate.y(),
                engine + " span bottom = child top");
        assertEquals(span.bottomEdge(), taxAmount.y(),
                engine + " span bottom = child top");
        assertEquals(bottom, taxRate.bottomEdge(),
                engine + " child bottom");
        assertEquals(span.x(), taxRate.x(), engine + " span left");
        assertEquals(span.rightEdge(), taxAmount.rightEdge(),
                engine + " span right");
        // Child divider below the span must not be swallowed.
        assertEquals(taxRate.rightEdge(), taxAmount.x(),
                engine + " child divider x");
        assertTrue(taxRate.right() > 0 && taxAmount.left() > 0,
                engine + " child divider pens " + taxRate + " / "
                        + taxAmount);
        assertTrue(span.bottom() > 0 && taxRate.top() > 0
                && taxAmount.top() > 0,
                engine + " span/child horizontal pens");
        for (Placed cell : header) {
            assertAllPens(engine, cell);
        }
    }

    private static void assertDetailDividers(String engine,
            List<Placed> cells, String rowId) {
        Placed anchor = cells.stream()
                .filter(c -> c.text().equals(rowId)).findFirst()
                .orElseThrow();
        List<Placed> row = cells.stream()
                .filter(c -> c.page() == anchor.page()
                        && c.y() == anchor.y()
                        && c.height() == anchor.height())
                .sorted(Comparator.comparingInt(Placed::x))
                .toList();
        assertEquals(9, row.size(),
                engine + " detail cells " + rowId + ": " + row);
        for (int i = 0; i + 1 < row.size(); i++) {
            assertEquals(row.get(i).rightEdge(), row.get(i + 1).x(),
                    engine + " adjacent divider x " + row.get(i)
                            + " / " + row.get(i + 1));
            assertTrue(row.get(i).right() > 0
                    && row.get(i + 1).left() > 0,
                    engine + " adjacent divider pens "
                            + row.get(i));
        }
        for (Placed cell : row) {
            assertAllPens(engine, cell);
        }
    }

    private static void assertFooterGeometry(String engine,
            List<Placed> cells) {
        Placed label = cells.stream()
                .filter(c -> c.text().equals("TỔNG CỘNG"))
                .findFirst().orElseThrow(() -> new AssertionError(
                        engine + " footer label missing"));
        List<Placed> row = cells.stream()
                .filter(c -> c.page() == label.page()
                        && c.y() == label.y()
                        && c.height() == label.height()
                        && c.x() >= label.x())
                .sorted(Comparator.comparingInt(Placed::x))
                .toList();
        assertTiled(engine, "footer", row);
        // Label spans STT + 3 leaves: wider than any single
        // detail column, right edge on a leaf boundary.
        Placed firstDetail = cells.stream()
                .filter(c -> c.text().equals("HD-001"))
                .findFirst().orElseThrow();
        assertTrue(label.x() < firstDetail.x(),
                engine + " footer label includes STT column");
        assertTrue(label.width() > 100,
                engine + " footer label span width " + label);
        for (int i = 0; i + 1 < row.size(); i++) {
            assertEquals(row.get(i).rightEdge(), row.get(i + 1).x(),
                    engine + " footer divider x " + row);
        }
        for (Placed cell : row) {
            assertAllPens(engine, cell);
            assertTrue(cell.text().isEmpty()
                    || cell.text().equals("TỔNG CỘNG")
                    || cell.text().equals(TOTAL_AMOUNT)
                    || cell.text().equals(TOTAL_TAX),
                    engine + " footer blank cell prints nothing: "
                            + cell);
        }
        assertTrue(row.stream().anyMatch(
                c -> c.text().equals(TOTAL_AMOUNT)
                        || c.text().equals("12.000")),
                engine + " footer amount total " + row);
    }

    // ---------- tests ----------

    @Test
    void headerDetailFooterBordersAllEngines() throws Exception {
        for (String engine : ENGINES) {
            Map<String, Object> def = invoiceDef(engine, "REPEAT");
            assertEquals(List.of(), validator.validate(def)
                    .stream().map(e -> e.code()).toList(),
                    engine + " valid");
            JasperPrint print = renderer.fill(def, rows(3),
                    Map.of());
            List<Placed> cells = placed(print);
            assertHeaderGeometry(engine, cells, 1);
            assertDetailDividers(engine, cells, "HD-001");
            assertDetailDividers(engine, cells, "HD-003");
            // Footer totals for 3 rows: 12.000 / 1.200.
            Placed label = byText(cells, "TỔNG CỘNG", 1);
            List<Placed> footer = cells.stream()
                    .filter(c -> c.page() == 1
                            && c.y() == label.y()
                            && c.height() == label.height())
                    .toList();
            assertTiled(engine, "footer", footer);
            for (Placed cell : footer) {
                assertAllPens(engine, cell);
            }
            assertTrue(footer.stream().anyMatch(
                    c -> c.text().equals("12.000")),
                    engine + " footer amount " + footer);
            assertTrue(footer.stream().anyMatch(
                    c -> c.text().equals("1.200")),
                    engine + " footer tax " + footer);
        }
    }

    @Test
    void flat120HeaderModesAllEngines() throws Exception {
        List<String> expectedIds = new ArrayList<>();
        for (int i = 1; i <= 120; i++) {
            expectedIds.add(String.format("HD-%03d", i));
        }
        for (String engine : ENGINES) {
            for (String mode : List.of("REPEAT", "FIRST",
                    "NONE")) {
                JasperPrint print = renderer.fill(
                        invoiceDef(engine, mode), rows(120),
                        Map.of());
                int pages = print.getPages().size();
                assertTrue(pages >= 3,
                        engine + " " + mode + " multi-page: "
                                + pages);
                List<Placed> cells = placed(print);
                List<String> ids = cells.stream()
                        .filter(c -> c.text()
                                .matches("HD-\\d{3}"))
                        .sorted(Comparator
                                .comparingInt(Placed::page)
                                .thenComparingInt(Placed::y)
                                .thenComparingInt(Placed::x))
                        .map(Placed::text).toList();
                assertEquals(expectedIds, ids,
                        engine + " " + mode + " row order/no loss");
                // Totals once, on the last page.
                for (String total : List.of(TOTAL_AMOUNT,
                        TOTAL_TAX)) {
                    List<Placed> hits = cells.stream()
                            .filter(c -> c.text().equals(total))
                            .toList();
                    assertEquals(1, hits.size(),
                            engine + " " + mode + " total "
                                    + total + " hits " + hits);
                    assertEquals(pages, hits.get(0).page(),
                            engine + " " + mode + " total page");
                }
                List<Integer> headerPages = cells.stream()
                        .filter(c -> c.text()
                                .equals("Tiền thuế GTGT"))
                        .map(Placed::page).distinct().sorted()
                        .toList();
                List<Integer> sttPages = cells.stream()
                        .filter(c -> c.text().equals("STT"))
                        .map(Placed::page).distinct().sorted()
                        .toList();
                switch (mode) {
                    case "REPEAT" -> {
                        assertEquals(pages, headerPages.size(),
                                engine + " REPEAT header pages "
                                        + headerPages);
                        assertEquals(headerPages, sttPages,
                                engine + " REPEAT STT pages");
                        for (int page : headerPages) {
                            assertHeaderGeometry(engine, cells,
                                    page);
                        }
                    }
                    case "FIRST" -> {
                        assertEquals(List.of(1), headerPages,
                                engine + " FIRST header pages");
                        assertEquals(List.of(1), sttPages,
                                engine + " FIRST STT pages");
                        assertHeaderGeometry(engine, cells, 1);
                    }
                    default -> {
                        assertEquals(List.of(), headerPages,
                                engine + " NONE header pages");
                        assertEquals(List.of(), sttPages,
                                engine + " NONE STT pages");
                    }
                }
                assertDetailDividers(engine, cells, "HD-001");
                assertDetailDividers(engine, cells, "HD-060");
                assertDetailDividers(engine, cells, "HD-120");
                assertFooterGeometry(engine, cells);
                System.out.println("[border-oracle] " + engine
                        + " " + mode + " pages=" + pages
                        + " headerPages=" + headerPages);
            }
        }
    }

    @Test
    void exportParseBackAllEngines() throws Exception {
        for (String engine : ENGINES) {
            Map<String, Object> def = invoiceDef(engine, "REPEAT");
            byte[] pdf = renderer.render(def, rows(120), Map.of(),
                    JasperReportRenderer.Format.PDF);
            byte[] xlsx = renderer.render(def, rows(120),
                    Map.of(), JasperReportRenderer.Format.XLSX);
            byte[] docx = renderer.render(def, rows(120),
                    Map.of(), JasperReportRenderer.Format.DOCX);
            String slug = engine.toLowerCase(
                    java.util.Locale.ROOT);
            evidence("border-" + slug + "-120.pdf", pdf);
            evidence("border-" + slug + "-120.xlsx", xlsx);
            evidence("border-" + slug + "-120.docx", docx);
            assertPdf(engine, pdf, true);
            assertXlsx(engine, xlsx);
            assertDocx(engine, docx);

            byte[] firstPdf = renderer.render(
                    invoiceDef(engine, "FIRST"), rows(120),
                    Map.of(), JasperReportRenderer.Format.PDF);
            evidence("border-" + slug + "-first-120.pdf",
                    firstPdf);
            List<String> firstPages = pdfPages(firstPdf);
            assertTrue(firstPages.get(0)
                    .contains("Tiền thuế GTGT"),
                    engine + " FIRST pdf header page1");
            for (int i = 1; i < firstPages.size(); i++) {
                assertFalse(firstPages.get(i)
                        .contains("Tiền thuế GTGT"),
                        engine + " FIRST pdf header page "
                                + (i + 1));
            }
            byte[] nonePdf = renderer.render(
                    invoiceDef(engine, "NONE"), rows(120),
                    Map.of(), JasperReportRenderer.Format.PDF);
            for (String page : pdfPages(nonePdf)) {
                assertFalse(page.contains("Tiền thuế GTGT"),
                        engine + " NONE pdf header");
            }
        }
    }

    // ---------- PDF parse-back ----------

    private static List<String> pdfPages(byte[] pdf)
            throws Exception {
        PdfReader reader = new PdfReader(
                new ByteArrayInputStream(pdf));
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        List<String> pages = new ArrayList<>();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            pages.add(extractor.getTextFromPage(i));
        }
        reader.close();
        return pages;
    }

    private static void assertPdf(String engine, byte[] pdf,
            boolean repeat) throws Exception {
        List<String> pages = pdfPages(pdf);
        assertTrue(pages.size() >= 3,
                engine + " pdf pages " + pages.size());
        String all = String.join("\n", pages);
        int cursor = -1;
        for (int i = 1; i <= 120; i++) {
            String id = String.format("HD-%03d", i);
            int at = all.indexOf(id, cursor + 1);
            assertTrue(at > cursor,
                    engine + " pdf row order " + id);
            cursor = at;
        }
        assertTrue(all.contains(TOTAL_AMOUNT),
                engine + " pdf total amount");
        assertTrue(all.contains(TOTAL_TAX),
                engine + " pdf total tax");
        if (repeat) {
            for (int i = 0; i < pages.size(); i++) {
                assertTrue(pages.get(i)
                        .contains("Tiền thuế GTGT"),
                        engine + " pdf REPEAT header page "
                                + (i + 1));
                assertTrue(pages.get(i).contains("Thuế suất"),
                        engine + " pdf child header page "
                                + (i + 1));
            }
        }
    }

    // ---------- XLSX parse-back ----------

    private record XlsxCell(String ref, int col, int row,
            int style, String value) {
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

    private static int columnOf(String ref) {
        int col = 0;
        for (int i = 0; i < ref.length()
                && Character.isLetter(ref.charAt(i)); i++) {
            col = col * 26 + (ref.charAt(i) - 'A' + 1);
        }
        return col;
    }

    private static int rowOf(String ref) {
        return Integer.parseInt(
                ref.replaceAll("[A-Z]", ""));
    }

    private static boolean numericEquals(String value,
            double expected) {
        try {
            return Math.abs(Double.parseDouble(value) - expected)
                    < 0.01;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String columnName(int col) {
        StringBuilder name = new StringBuilder();
        int value = col;
        while (value > 0) {
            name.insert(0, (char) ('A' + (value - 1) % 26));
            value = (value - 1) / 26;
        }
        return name.toString();
    }

    private static void assertXlsx(String engine, byte[] xlsx)
            throws Exception {
        Map<String, String> xml = zipXml(xlsx);
        String sheet = xml.get("xl/worksheets/sheet1.xml");
        String styles = xml.get("xl/styles.xml");
        String shared = xml.getOrDefault("xl/sharedStrings.xml",
                "");
        List<String> strings = new ArrayList<>();
        Matcher si = Pattern.compile("<si>(.*?)</si>",
                Pattern.DOTALL).matcher(shared);
        while (si.find()) {
            StringBuilder text = new StringBuilder();
            Matcher t = Pattern.compile(
                    "<t[^>]*>([^<]*)</t>").matcher(si.group(1));
            while (t.find()) {
                text.append(t.group(1));
            }
            strings.add(text.toString());
        }
        // Borders: styled sides per borderId; xf -> borderId.
        List<List<String>> borders = new ArrayList<>();
        Matcher borderMatcher = Pattern.compile(
                "<border>(.*?)</border>", Pattern.DOTALL)
                .matcher(styles);
        while (borderMatcher.find()) {
            List<String> sides = new ArrayList<>();
            Matcher side = Pattern.compile(
                    "<(left|right|top|bottom) style=")
                    .matcher(borderMatcher.group(1));
            while (side.find()) {
                sides.add(side.group(1));
            }
            borders.add(sides);
        }
        List<Integer> xfBorder = new ArrayList<>();
        String cellXfs = styles.substring(
                styles.indexOf("<cellXfs"));
        Matcher xf = Pattern.compile("<xf [^>]*borderId=\"(\\d+)\"")
                .matcher(cellXfs);
        while (xf.find()) {
            xfBorder.add(Integer.parseInt(xf.group(1)));
        }
        Map<String, XlsxCell> cells = new LinkedHashMap<>();
        Matcher cellMatcher = Pattern.compile(
                "<c r=\"([A-Z]+\\d+)\"(?: s=\"(\\d+)\")?"
                        + "(?: t=\"(\\w+)\")?[^>]*(?:/>|>"
                        + "(?:<v>([^<]*)</v>)?</c>)")
                .matcher(sheet);
        while (cellMatcher.find()) {
            String ref = cellMatcher.group(1);
            int style = cellMatcher.group(2) == null ? 0
                    : Integer.parseInt(cellMatcher.group(2));
            String raw = cellMatcher.group(4);
            String value = raw == null ? ""
                    : "s".equals(cellMatcher.group(3))
                            ? strings.get(
                                    Integer.parseInt(raw))
                            : raw;
            cells.put(ref, new XlsxCell(ref, columnOf(ref),
                    rowOf(ref), style, value));
        }
        // Row ids in sheet order, totals numeric.
        List<String> ids = cells.values().stream()
                .filter(c -> c.value().matches("HD-\\d{3}"))
                .sorted(Comparator.comparingInt(XlsxCell::row)
                        .thenComparingInt(XlsxCell::col))
                .map(XlsxCell::value).toList();
        assertEquals(120, ids.size(), engine + " xlsx ids");
        assertEquals("HD-001", ids.get(0), engine + " xlsx first");
        assertEquals("HD-120", ids.get(119),
                engine + " xlsx last");
        for (int i = 0; i < 120; i++) {
            assertEquals(String.format("HD-%03d", i + 1),
                    ids.get(i), engine + " xlsx order " + i);
        }
        assertTrue(cells.values().stream().anyMatch(
                c -> numericEquals(c.value(), 14520000d)),
                engine + " xlsx total amount cell " + cells.values()
                        .stream().map(XlsxCell::value).toList());
        assertTrue(cells.values().stream().anyMatch(
                c -> numericEquals(c.value(), 1452000d)),
                engine + " xlsx total tax cell");
        // Merged regions: every cell carries the strongest
        // border of the range (Excel merged-edge rule).
        List<String> merges = new ArrayList<>();
        Matcher mergeMatcher = Pattern.compile(
                "<mergeCell ref=\"([A-Z]+\\d+:[A-Z]+\\d+)\"/>")
                .matcher(sheet);
        while (mergeMatcher.find()) {
            merges.add(mergeMatcher.group(1));
        }
        assertFalse(merges.isEmpty(), engine + " xlsx merges");
        boolean spanMerge = false;
        boolean verticalMerge = false;
        boolean footerMerge = false;
        for (String merge : merges) {
            String[] parts = merge.split(":");
            int c1 = columnOf(parts[0]);
            int r1 = rowOf(parts[0]);
            int c2 = columnOf(parts[1]);
            int r2 = rowOf(parts[1]);
            XlsxCell topLeft = cells.get(parts[0]);
            if (topLeft != null
                    && topLeft.value().equals("Tiền thuế GTGT")) {
                spanMerge = true;
                assertEquals(2, c2 - c1 + 1,
                        engine + " xlsx span merge width");
                // Child divider below the span: adjacent cells
                // in the row under the merge, both bordered.
                XlsxCell leftChild = cells.get(
                        columnName(c1) + (r2 + 1));
                XlsxCell rightChild = cells.get(
                        columnName(c1 + 1) + (r2 + 1));
                assertEquals("Thuế suất", leftChild.value(),
                        engine + " xlsx child left");
                assertEquals("Tiền thuế", rightChild.value(),
                        engine + " xlsx child right");
                assertTrue(borders.get(xfBorder
                        .get(leftChild.style()))
                        .contains("right"),
                        engine + " xlsx child divider right");
                assertTrue(borders.get(xfBorder
                        .get(rightChild.style()))
                        .contains("left"),
                        engine + " xlsx child divider left");
            }
            if (topLeft != null
                    && topLeft.value().equals("TỔNG CỘNG")) {
                footerMerge = true;
                assertTrue(c2 - c1 + 1 >= 4,
                        engine + " xlsx footer label merge "
                                + merge);
            }
            if (r2 > r1 && c2 == c1) {
                verticalMerge = true;
            }
            int strongest = 0;
            for (int r = r1; r <= r2; r++) {
                for (int c = c1; c <= c2; c++) {
                    XlsxCell cell = cells.get(
                            columnName(c) + r);
                    if (cell != null) {
                        strongest = Math.max(strongest, borders
                                .get(xfBorder.get(cell.style()))
                                .size());
                    }
                }
            }
            if (strongest == 0) {
                continue;
            }
            for (int r = r1; r <= r2; r++) {
                for (int c = c1; c <= c2; c++) {
                    XlsxCell cell = cells.get(
                            columnName(c) + r);
                    assertTrue(cell != null,
                            engine + " xlsx merged cell exists "
                                    + merge + " " + columnName(c)
                                    + r);
                    assertEquals(strongest, borders.get(xfBorder
                            .get(cell.style())).size(),
                            engine + " xlsx merged border all "
                                    + "cells " + merge + " "
                                    + cell.ref());
                }
            }
        }
        assertTrue(spanMerge, engine + " xlsx span merge present");
        assertTrue(verticalMerge,
                engine + " xlsx uncovered vertical merge");
        assertTrue(footerMerge,
                engine + " xlsx footer merge present");
    }

    // ---------- DOCX parse-back ----------

    private record DocxCell(String text, int gridSpan,
            String vMerge, Map<String, String> borders) {
    }

    private static List<List<DocxCell>> docxRows(byte[] docx)
            throws Exception {
        String document = zipXml(docx).get("word/document.xml");
        List<List<DocxCell>> rows = new ArrayList<>();
        Matcher rowMatcher = Pattern.compile(
                "<w:tr[ >].*?</w:tr>", Pattern.DOTALL)
                .matcher(document);
        while (rowMatcher.find()) {
            List<DocxCell> row = new ArrayList<>();
            Matcher cellMatcher = Pattern.compile(
                    "<w:tc>.*?</w:tc>", Pattern.DOTALL)
                    .matcher(rowMatcher.group());
            while (cellMatcher.find()) {
                String tc = cellMatcher.group();
                StringBuilder text = new StringBuilder();
                Matcher t = Pattern.compile(
                        "<w:t[^>]*>([^<]*)</w:t>").matcher(tc);
                while (t.find()) {
                    text.append(t.group(1));
                }
                Matcher gs = Pattern.compile(
                        "gridSpan w:val=\"(\\d+)\"").matcher(tc);
                Matcher vm = Pattern.compile(
                        "<w:vMerge(?: w:val=\"(\\w+)\")?\\s*/>")
                        .matcher(tc);
                Map<String, String> borders = new LinkedHashMap<>();
                Matcher b = Pattern.compile(
                        "<w:(top|left|bottom|right) [^>]*w:val="
                                + "\"([^\"]+)\"").matcher(tc);
                // Only tcBorders sides count, not tcMar.
                int bordersAt = tc.indexOf("tcBorders");
                if (bordersAt >= 0) {
                    Matcher inner = Pattern.compile(
                            "<w:(top|left|bottom|right) [^>]*w:val="
                                    + "\"([^\"]+)\"")
                            .matcher(tc.substring(bordersAt));
                    while (inner.find()) {
                        borders.put(inner.group(1),
                                inner.group(2));
                    }
                }
                row.add(new DocxCell(text.toString(),
                        gs.find() ? Integer.parseInt(gs.group(1))
                                : 1,
                        vm.find()
                                ? vm.group(1) == null ? "continue"
                                        : vm.group(1)
                                : null,
                        borders));
            }
            rows.add(row);
        }
        return rows;
    }

    private static void assertDocx(String engine, byte[] docx)
            throws Exception {
        List<List<DocxCell>> rows = docxRows(docx);
        List<String> texts = rows.stream().flatMap(List::stream)
                .map(DocxCell::text).toList();
        int cursor = -1;
        for (int i = 1; i <= 120; i++) {
            String id = String.format("HD-%03d", i);
            int at = texts.indexOf(id);
            assertTrue(at > cursor,
                    engine + " docx row order " + id);
            cursor = at;
        }
        assertTrue(texts.contains(TOTAL_AMOUNT),
                engine + " docx total amount");
        assertTrue(texts.contains(TOTAL_TAX),
                engine + " docx total tax");
        // Span cell: gridSpan 2 + tcBorders single on outer edges.
        DocxCell span = null;
        int spanRow = -1;
        int spanCol = -1;
        for (int r = 0; r < rows.size(); r++) {
            int col = 0;
            for (DocxCell cell : rows.get(r)) {
                if (cell.text().equals("Tiền thuế GTGT")) {
                    span = cell;
                    spanRow = r;
                    spanCol = col;
                }
                col += cell.gridSpan();
            }
        }
        assertTrue(span != null, engine + " docx span cell");
        assertEquals(2, span.gridSpan(),
                engine + " docx span gridSpan");
        for (String side : List.of("top", "left", "bottom",
                "right")) {
            assertEquals("single", span.borders().get(side),
                    engine + " docx span tcBorder " + side);
        }
        // Child row below: Thuế suất | Tiền thuế divider.
        List<DocxCell> childRow = rows.get(spanRow + 1);
        List<DocxCell> expanded = new ArrayList<>();
        for (DocxCell cell : childRow) {
            for (int i = 0; i < cell.gridSpan(); i++) {
                expanded.add(cell);
            }
        }
        assertEquals("Thuế suất", expanded.get(spanCol).text(),
                engine + " docx child left");
        assertEquals("Tiền thuế",
                expanded.get(spanCol + 1).text(),
                engine + " docx child right");
        assertEquals("single",
                expanded.get(spanCol).borders().get("right"),
                engine + " docx child divider right");
        assertEquals("single",
                expanded.get(spanCol + 1).borders().get("left"),
                engine + " docx child divider left");
        // Uncovered STT: vMerge restart, continue below, no
        // interior horizontal border through the merged cell.
        DocxCell stt = rows.get(spanRow).get(0);
        assertEquals("STT", stt.text(), engine + " docx STT cell");
        assertEquals("restart", stt.vMerge(),
                engine + " docx STT vMerge restart");
        assertEquals("nil", stt.borders().get("bottom"),
                engine + " docx STT interior bottom cleared");
        DocxCell sttContinue = rows.get(spanRow + 1).get(0);
        assertEquals("continue", sttContinue.vMerge(),
                engine + " docx STT vMerge continue");
        assertEquals("nil", sttContinue.borders().get("top"),
                engine + " docx STT interior top cleared");
        assertEquals("single",
                sttContinue.borders().get("bottom"),
                engine + " docx STT outer bottom");
        // Footer label span borders.
        DocxCell footer = rows.stream().flatMap(List::stream)
                .filter(c -> c.text().equals("TỔNG CỘNG"))
                .findFirst().orElseThrow();
        assertTrue(footer.gridSpan() >= 4,
                engine + " docx footer gridSpan " + footer);
        for (String side : List.of("top", "left", "bottom",
                "right")) {
            assertEquals("single", footer.borders().get(side),
                    engine + " docx footer tcBorder " + side);
        }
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
}
