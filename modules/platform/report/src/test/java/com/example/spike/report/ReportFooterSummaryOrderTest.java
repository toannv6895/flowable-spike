package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportGateTrace;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * ORACLE_ONLY regression for the designer E2E invoice-C defect
 * (2026-12-27, RG-ORD-001): the flat table footer "Cộng" printed
 * at the end of the last page AFTER the authored SUMMARY closing
 * (Tổng thanh toán / amount-words / Ghi chú / chữ ký). Designer
 * proof already exists in the E2E evidence; this hand-built
 * fixture only proves compiler/renderer ordering and the Report
 * Gate trace contract, never designer proof.
 *
 * <p>Closing order contract, every engine: last detail row ->
 * table footer Cộng -> authored SUMMARY (Tổng -> amount-words /
 * Ghi chú -> chữ ký). An engine that cannot lower the authored
 * SUMMARY closing must fail closed, never print Cộng after the
 * signature.
 */
class ReportFooterSummaryOrderTest {

    private static final String WORDS =
            "Ba trăm năm mươi sáu triệu bốn trăm nghìn";
    private static final List<String> CLOSING = List.of(
            "HDROW-080", "Cộng", "Tổng thanh toán", WORDS,
            "Ghi chú", "Người bán hàng", "Nguyễn Văn Bán");
    /** Mirrors tools/report-gate/report_gate.py ROLE_ORDER. */
    private static final Map<String, Integer> ROLE_ORDER = Map.of(
            "PAGE_HEADER", 0, "TITLE", 1, "MASTER_BLOCK", 2,
            "COLUMN_HEADER", 3, "DETAIL", 4, "GROUP_TOTAL", 5,
            "GRAND_TOTAL", 6, "GROUP_NOTE", 7, "SUMMARY", 8,
            "PAGE_FOOTER", 9);

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    // ---------- fixture (ORACLE_ONLY, see class javadoc) ----------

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
            double height, List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        band.put("height", mm(height));
        band.put("elements", elements);
        return band;
    }

    /**
     * Invoice-C shape: flat 80-row table, footer label Cộng with
     * SUM totals, authored SUMMARY closing. {@code fieldClosing}
     * reads grandTotal from the last row (designer C); the native
     * table runs free bands on an empty main row, so its closing
     * carries the same visible text as literals instead.
     */
    private static Map<String, Object> invoiceDef(String engine,
            boolean fieldClosing) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "footer-summary-order");
        def.put("name", "footer-summary-order");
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
                Map.of("key", "item", "label", "Tên hàng",
                        "type", "STRING"),
                Map.of("key", "amount", "label", "Thành tiền",
                        "type", "MONEY"),
                Map.of("key", "vat", "label", "Tiền thuế GTGT",
                        "type", "MONEY"),
                Map.of("key", "rate", "label", "Thuế suất",
                        "type", "NUMBER"),
                Map.of("key", "total", "label", "Tổng dòng",
                        "type", "MONEY"),
                Map.of("key", "grandTotal",
                        "label", "Tổng thanh toán", "type", "MONEY")));
        def.put("dataset", dataset);
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", engine);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "Cộng",
                "colSpan", 1, "align", "RIGHT"));
        table.put("columns", List.of(
                col("item", "Tên hàng", 70, Map.of()),
                col("amount", "Thành tiền", 32, Map.of(
                        "align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount"))),
                col("vat", "Tiền thuế GTGT", 32, Map.of(
                        "align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("vat"))),
                col("rate", "Thuế suất", 18, Map.of(
                        "align", "RIGHT", "format", "#,##0")),
                col("total", "Tổng dòng", 34, Map.of(
                        "align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("total")))));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        List<Map<String, Object>> summary = new ArrayList<>();
        summary.add(el("grandLabel", "TEXT", 0, 0, 60, 7,
                Map.of("text", "Tổng thanh toán:")));
        summary.add(fieldClosing
                ? el("grandValue", "FIELD", 62, 0, 50, 7, Map.of(
                        "expression", fld("grandTotal"),
                        "format", "#,##0"))
                : el("grandValue", "TEXT", 62, 0, 50, 7,
                        Map.of("text", "356.400.000")));
        summary.add(fieldClosing
                ? el("words", "FIELD", 0, 8, 186, 7, Map.of(
                        "expression", Map.of("kind", "FUNCTION",
                                "function", "AMOUNT_WORDS_VI",
                                "args", List.of(
                                        fld("grandTotal")))))
                : el("words", "TEXT", 0, 8, 186, 7,
                        Map.of("text", WORDS)));
        summary.add(el("note", "TEXT", 0, 16, 186, 7, Map.of(
                "text", "Ghi chú: kiểm tra hàng trước khi ký")));
        summary.add(el("sign", "SIGNATURE", 116, 25, 70, 18,
                Map.of("text", "Người bán hàng", "expression",
                        Map.of("kind", "LITERAL",
                                "value", "Nguyễn Văn Bán"))));
        def.put("bands", List.of(
                band("title", "TITLE", 9, List.of(
                        el("doc", "TEXT", 0, 0, 186, 7, Map.of(
                                "text",
                                "HOÁ ĐƠN GIÁ TRỊ GIA TĂNG")))),
                band("detail", "DETAIL", 6, List.of(tableEl)),
                band("summary", "SUMMARY", 45, summary)));
        return def;
    }

    /** Oracle: 80 x (4.050.000 + 405.000) = 356.400.000. */
    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 80; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("item", String.format("HDROW-%03d", i));
            row.put("amount", new BigDecimal("4050000"));
            row.put("vat", new BigDecimal("405000"));
            row.put("rate", new BigDecimal("10"));
            row.put("total", new BigDecimal("4455000"));
            row.put("grandTotal", new BigDecimal("356400000"));
            rows.add(row);
        }
        return rows;
    }

    // ---------- order inspection ----------

    private record Placed(String text, int page, int x, int y) {
    }

    private static void collect(List<JRPrintElement> elements,
            int ox, int oy, int page, List<Placed> out) {
        for (JRPrintElement element : elements) {
            int x = ox + element.getX();
            int y = oy + element.getY();
            if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), x, y, page, out);
            } else if (element instanceof JRPrintText text
                    && text.getFullText() != null
                    && !text.getFullText().isBlank()) {
                out.add(new Placed(text.getFullText().strip(),
                        page, x, y));
            }
        }
    }

    private static List<Placed> placed(JasperPrint print) {
        List<Placed> out = new ArrayList<>();
        for (int p = 0; p < print.getPages().size(); p++) {
            collect(print.getPages().get(p).getElements(), 0, 0,
                    p + 1, out);
        }
        out.sort(Comparator.comparingInt(Placed::page)
                .thenComparingInt(Placed::y)
                .thenComparingInt(Placed::x));
        return out;
    }

    private static void assertClosingOrder(String engine,
            JasperPrint print) {
        List<Placed> cells = placed(print);
        List<Integer> positions = new ArrayList<>();
        for (String marker : CLOSING) {
            int at = -1;
            for (int i = 0; i < cells.size(); i++) {
                if (cells.get(i).text().contains(marker)) {
                    at = i;
                    break;
                }
            }
            assertTrue(at >= 0, engine + " missing [" + marker
                    + "] in " + cells);
            positions.add(at);
        }
        for (int i = 1; i < positions.size(); i++) {
            assertTrue(positions.get(i - 1) < positions.get(i),
                    engine + " closing order detail -> Cộng -> Tổng"
                            + " -> amount-words/Ghi chú -> chữ ký"
                            + " broken at " + CLOSING.get(i - 1)
                            + " -> " + CLOSING.get(i) + ": "
                            + CLOSING.stream().map(marker -> marker
                                    + "@" + cells.get(positions
                                            .get(CLOSING
                                                    .indexOf(marker))))
                                    .toList());
        }
        // Footer totals stay on the Cộng row itself.
        Placed cong = cells.get(positions.get(1));
        assertTrue(cells.stream().anyMatch(c -> c.page() == cong.page()
                && Math.abs(c.y() - cong.y()) <= 3
                && c.text().contains("356.400.000")),
                engine + " Cộng row carries 356.400.000: " + cells);
    }

    /**
     * Report Gate trace order assertion (RG-ORD-001): per page the
     * trace role ranks are non-decreasing, the Cộng row is a total
     * role, and every authored SUMMARY closing element is SUMMARY
     * after it. The trace stays labelled ORACLE_ONLY.
     */
    private static void assertGateTraceOrder(String engine,
            JasperPrint print) {
        List<String> rowIds = new ArrayList<>();
        for (int i = 1; i <= 80; i++) {
            rowIds.add(String.format("HDROW-%03d", i));
        }
        Map<String, Object> trace = ReportGateTrace.fromPrint(print,
                engine, rowIds, "356400000", "GRID", "REPEAT");
        Map<?, ?> proof = (Map<?, ?>) trace.get("proof");
        assertEquals("ORACLE_ONLY", proof.get("label"), engine);
        assertEquals(false, proof.get("claimsDesignerProof"), engine);
        assertEquals(rowIds, trace.get("renderedRowIds"), engine);
        int congAt = -1;
        int firstSummaryAt = -1;
        int seq = 0;
        for (Object pageObj : (List<?>) trace.get("pages")) {
            Map<?, ?> page = (Map<?, ?>) pageObj;
            List<Map<?, ?>> elements = new ArrayList<>();
            for (Object elObj : (List<?>) page.get("elements")) {
                elements.add((Map<?, ?>) elObj);
            }
            elements.sort(Comparator
                    .comparingInt((Map<?, ?> e) -> ((Number) e
                            .get("y")).intValue())
                    .thenComparingInt(e -> ((Number) e.get("x"))
                            .intValue()));
            int previousRank = -1;
            for (Map<?, ?> element : elements) {
                seq++;
                String role = String.valueOf(element.get("role"));
                String text = String.valueOf(element.get("text"));
                if (text.strip().equals("Cộng")) {
                    assertTrue(role.equals("GROUP_TOTAL")
                            || role.equals("GRAND_TOTAL"),
                            engine + " Cộng role=" + role);
                    congAt = seq;
                }
                if (CLOSING.subList(2, CLOSING.size()).stream()
                        .anyMatch(text::contains)) {
                    assertEquals("SUMMARY", role, engine
                            + " authored SUMMARY closing [" + text
                            + "] must trace as SUMMARY");
                    if (firstSummaryAt < 0) {
                        firstSummaryAt = seq;
                    }
                }
                Integer rank = ROLE_ORDER.get(role);
                if (rank == null || role.equals("PAGE_HEADER")
                        || role.equals("PAGE_FOOTER")) {
                    continue;
                }
                assertTrue(rank >= previousRank, engine
                        + " RG-ORD-001 trace order broken on page "
                        + page.get("number") + " at [" + text
                        + "] role=" + role + " after rank "
                        + previousRank);
                previousRank = rank;
            }
        }
        assertTrue(congAt > 0 && firstSummaryAt > congAt, engine
                + " trace Cộng@" + congAt + " before SUMMARY@"
                + firstSummaryAt);
    }

    // ---------- tests ----------

    @Test
    void flattenFooterPrecedesAuthoredSummaryClosing()
            throws Exception {
        JasperPrint print = renderer.fill(
                invoiceDef("FLATTEN", true), rows(), Map.of());
        assertClosingOrder("FLATTEN", print);
        assertGateTraceOrder("FLATTEN", print);
    }

    @Test
    void nativeFooterPrecedesAuthoredSummaryClosing()
            throws Exception {
        JasperPrint print = renderer.fill(
                invoiceDef("NATIVE", false), rows(), Map.of());
        assertClosingOrder("NATIVE", print);
        assertGateTraceOrder("NATIVE", print);
    }

    @Test
    void dynamicJasperFailsClosedOnAuthoredSummaryClosing() {
        // Same semantics, fail-closed form: DynamicJasper cannot
        // lower a free authored SUMMARY closing, so it must refuse
        // rather than print Cộng after Tổng/chữ ký. When it learns
        // to lower one, replace this with the order assertions.
        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class,
                () -> renderer.fill(
                        invoiceDef("DYNAMICJASPER", true), rows(),
                        Map.of()));
        assertTrue(refused.getMessage() != null
                && refused.getMessage().contains(
                        "REPORT_DYNAMICJASPER_UNSUPPORTED"),
                String.valueOf(refused.getMessage()));
    }
}
