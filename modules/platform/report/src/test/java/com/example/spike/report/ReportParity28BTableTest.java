package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * PARITY28-B table semantics oracle: multi-table, MERGE_ROWS,
 * carry-forward, conditional style, tokenPolicy, child-lines.
 * Definitions here are the same IR the designer writes; the
 * designer-driven acceptance lives in team-b evidence.
 */
class ReportParity28BTableTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    // ---------------- 1 multi-table ----------------

    @Test
    void multiTableOwnDatasetGroupsTotalsAllFormats() throws Exception {
        Map<String, Object> def = baseDef("parity28b-multi");
        Map<String, Object> t1 = tableEl("bang1", List.of(
                col("itemName", "Tên hàng", 90, Map.of()),
                col("amount", "Thành tiền", 50, moneyFooter())),
                "TỔNG BẢNG MỘT");
        Map<String, Object> t2 = tableEl("bang2", List.of(
                col("dept", "Phòng ban", 90, Map.of()),
                col("cost", "Chi phí", 50,
                        Map.of("align", "RIGHT",
                                "format", "#,##0",
                                "footerExpression", sum("cost"),
                                "groupFooterExpression",
                                sum("cost")))),
                "TỔNG BẢNG HAI");
        spec(t2).put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "dept_cost", "maxRows", 1000,
                "fields", List.of(field("dept", "STRING"),
                        field("cost", "MONEY"))));
        spec(t2).put("groups", List.of(Map.of(
                "key", "byDept", "field", "dept",
                "displayMode", "MASTER_DETAIL")));
        spec(t2).put("groupFooterLabel", Map.of(
                "text", "Cộng phòng", "colSpan", 1,
                "align", "RIGHT"));
        t2.put("y", mm(8));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 16,
                        List.of(t1, t2))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        List<Map<String, Object>> rows1 = List.of(
                row("Bút bi", "100000"), row("Giấy A4", "200000"));
        Map<String, JasperReportRenderer.TableInput> tables = Map.of(
                "bang2", new JasperReportRenderer.TableInput(
                        List.of(Map.of("dept", "Kế toán",
                                        "cost", bd("300000")),
                                Map.of("dept", "Kế toán",
                                        "cost", bd("400000")),
                                Map.of("dept", "Kho",
                                        "cost", bd("50000"))),
                        Set.of()));
        for (String format : List.of("PDF", "XLSX", "DOCX")) {
            String text = formatText(def, rows1, tables, format);
            assertTrue(text.contains("TỔNG BẢNG MỘT")
                    || text.contains("300.000")
                    || text.contains("300000"), format + " t1");
            assertTrue(text.contains("Kế toán"), format + " dept");
            assertTrue(text.contains("750.000")
                    || text.contains("750000"),
                    format + " t2 total 750k: " + text);
            assertTrue(text.contains("700.000")
                    || text.contains("700000"),
                    format + " group subtotal");
        }
    }

    @Test
    void rootMergeFlattenPlusOwnNativeTable() throws Exception {
        // Designer PART1 shape: root MERGE_ROWS (FLATTEN winner)
        // + second own-dataset/groups table (explicit NATIVE).
        Map<String, Object> def = baseDef("parity28b-rootmerge");
        def.put("groups", List.of(Map.of(
                "key", "byItem", "field", "itemName",
                "displayMode", "MERGE_ROWS",
                "mergeColumnKeys", List.of("itemName"))));
        Map<String, Object> t1 = tableEl("bang1", List.of(
                col("itemName", "Tên hàng", 90, Map.of()),
                col("amount", "Thành tiền", 50,
                        Map.of("align", "RIGHT",
                                "format", "#,##0",
                                "footerExpression", sum("amount"),
                                "groupFooterExpression",
                                sum("amount")))),
                "TỔNG MỘT");
        spec(t1).put("engine", "FLATTEN");
        spec(t1).put("groupFooterLabel", Map.of(
                "text", "Cộng nhóm", "colSpan", 1,
                "align", "RIGHT"));
        Map<String, Object> t2 = tableEl("bang2", List.of(
                col("dept", "Phòng ban", 90, Map.of()),
                col("cost", "Chi phí", 50,
                        Map.of("align", "RIGHT",
                                "format", "#,##0",
                                "footerExpression", sum("cost"),
                                "groupFooterExpression",
                                sum("cost")))),
                "TỔNG HAI");
        spec(t2).put("engine", "NATIVE");
        spec(t2).put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "dept_cost", "maxRows", 1000,
                "sort", List.of(Map.of("field", "dept",
                        "direction", "ASC")),
                "fields", List.of(field("dept", "STRING"),
                        field("cost", "MONEY"))));
        spec(t2).put("groups", List.of(Map.of(
                "key", "byDept", "field", "dept",
                "displayMode", "MASTER_DETAIL")));
        spec(t2).put("groupFooterLabel", Map.of(
                "text", "Cộng phòng", "colSpan", 1,
                "align", "RIGHT"));
        t2.put("y", mm(40));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 68,
                        List.of(t1, t2)),
                band("groupfooter", "GROUP_FOOTER", "byItem", 8,
                        List.of())));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        List<Map<String, Object>> rows = List.of(
                row("Bút bi", "100000"), row("Bút bi", "200000"),
                row("Giấy A4", "50000"));
        Map<String, JasperReportRenderer.TableInput> tables = Map.of(
                "bang2", new JasperReportRenderer.TableInput(
                        List.of(Map.of("dept", "Kế toán",
                                        "cost", bd("300000")),
                                Map.of("dept", "Kế toán",
                                        "cost", bd("400000")),
                                Map.of("dept", "Kho",
                                        "cost", bd("50000"))),
                        Set.of()));
        for (String format : List.of("PDF", "XLSX", "DOCX")) {
            String text = formatText(def, rows, tables, format);
            assertTrue(text.contains("350.000")
                    || text.contains("350000"),
                    format + " t1 total: " + text);
            assertTrue(text.contains("Kế toán"),
                    format + " dept: " + text);
            assertTrue(text.contains("750.000")
                    || text.contains("750000"),
                    format + " t2 total: " + text);
            assertTrue(text.contains("700.000")
                    || text.contains("700000"),
                    format + " t2 subtotal: " + text);
        }
    }

    // ---------------- 2 merge + pairwise ----------------

    @Test
    void mergeOwnGroupsBesideNativeTable() throws Exception {
        Map<String, Object> def = baseDef("parity28b-merge-mix");
        Map<String, Object> t1 = tableEl("bang1", List.of(
                col("itemName", "Tên hàng", 90, Map.of()),
                col("amount", "Thành tiền", 50, moneyFooter())),
                "TỔNG MỘT");
        Map<String, Object> t2 = tableEl("bang2", List.of(
                col("itemName", "Tên hàng", 90, Map.of()),
                col("amount", "Thành tiền", 50,
                        Map.of("align", "RIGHT",
                                "format", "#,##0",
                                "footerExpression", sum("amount"),
                                "groupFooterExpression",
                                sum("amount")))),
                "TỔNG HAI");
        spec(t2).put("groups", List.of(Map.of(
                "key", "byItem", "field", "itemName",
                "displayMode", "MERGE_ROWS",
                "mergeColumnKeys", List.of("itemName"))));
        spec(t2).put("groupFooterLabel", Map.of(
                "text", "Cộng", "colSpan", 1, "align", "RIGHT"));
        t2.put("y", mm(8));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 16,
                        List.of(t1, t2))));
        List<Map<String, Object>> rows = List.of(
                row("Bút bi", "100000"), row("Bút bi", "200000"),
                row("Giấy", "50000"));
        String pdf = formatText(def, rows, Map.of(), "PDF");
        assertTrue(pdf.contains("TỔNG MỘT"), pdf);
        assertTrue(pdf.contains("TỔNG HAI"), pdf);
        assertTrue(pdf.contains("350.000"), pdf);
        String xlsx = formatText(def, rows, Map.of(), "XLSX");
        assertTrue(xlsx.contains("mergeCell")
                || xlsx.contains("350000"), xlsx);
    }

    @Test
    void mergeContinuationAcrossPages() throws Exception {
        Map<String, Object> def = baseDef("parity28b-merge-page");
        def.put("groups", List.of(Map.of(
                "key", "byItem", "field", "itemName",
                "displayMode", "MERGE_ROWS",
                "mergeColumnKeys", List.of("itemName"))));
        Map<String, Object> t = tableEl("bang", List.of(
                col("itemName", "Tên hàng", 90, Map.of()),
                col("amount", "Thành tiền", 50,
                        Map.of("align", "RIGHT",
                                "format", "#,##0",
                                "footerExpression", sum("amount"),
                                "groupFooterExpression",
                                sum("amount")))),
                "TỔNG");
        spec(t).put("engine", "FLATTEN");
        spec(t).put("groupFooterLabel", Map.of(
                "text", "Cộng nhóm", "colSpan", 1,
                "align", "RIGHT"));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 6, List.of(t)),
                band("gf", "GROUP_FOOTER", "byItem", 8,
                        List.of())));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            rows.add(row("Bút bi", "1000"));
        }
        rows.add(row("Giấy A4", "50000"));
        JasperPrint print = renderer.fill(def, rows, Map.of(),
                Set.of(), Map.of());
        assertTrue(print.getPages().size() >= 2,
                "pages=" + print.getPages().size());
        String page2 = join(pageTexts(print, 1));
        assertTrue(page2.contains("(tiếp)"),
                "continuation label p2: " + page2);
        String pdf = formatText(def, rows, Map.of(), "PDF");
        assertTrue(pdf.contains("(tiếp)"), pdf);
        assertTrue(pdf.contains("130.000"), pdf);
        String xlsx = formatText(def, rows, Map.of(), "XLSX");
        assertTrue(xlsx.contains("mergeCell")
                || xlsx.contains("130000"), xlsx);
    }

    @Test
    void conditionalStyleWithGroup() throws Exception {
        // Pairwise conditional x group.
        Map<String, Object> def = baseDef("parity28b-cond-group");
        def.put("groups", List.of(Map.of(
                "key", "byItem", "field", "itemName",
                "displayMode", "MASTER_DETAIL")));
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = (Map<String, Object>)
                def.get("dataset");
        dataset.put("sort", List.of(Map.of("field", "itemName",
                "direction", "ASC")));
        Map<String, Object> amount = col("amount", "Thành tiền",
                50, Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount")));
        amount.put("conditionalStyle", Map.of(
                "expression", Map.of("kind", "BINARY",
                        "operator", "GT",
                        "args", List.of(fld("amount"),
                                Map.of("kind", "LITERAL",
                                        "value", 150000))),
                "style", Map.of("backgroundColor", "#FCE8E6",
                        "color", "#B3261E", "bold", true)));
        Map<String, Object> t = tableEl("bang", List.of(
                col("itemName", "Tên hàng", 90, Map.of()), amount),
                "TỔNG");
        spec(t).put("groupFooterLabel", Map.of(
                "text", "Cộng nhóm", "colSpan", 1,
                "align", "RIGHT"));
        def.put("bands", List.of(titleBand(),
                band("gh", "GROUP_HEADER", "byItem", 8,
                        List.of()),
                band("detail", "DETAIL", null, 6, List.of(t)),
                band("gf", "GROUP_FOOTER", "byItem", 8,
                        List.of())));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        JasperPrint print = renderer.fill(def,
                List.of(row("Bút bi", "100000"),
                        row("Bút bi", "200000"),
                        row("Giấy", "50000")),
                Map.of(), Set.of(), Map.of());
        java.awt.Color big = null;
        java.awt.Color small = null;
        for (int page = 0; page < print.getPages().size();
                page++) {
            for (JRPrintText text : pageTexts(print, page)) {
                String v = text.getFullText() == null ? ""
                        : text.getFullText().trim();
                if (v.equals("200.000")) {
                    big = text.getBackcolor();
                }
                if (v.equals("100.000")) {
                    small = text.getBackcolor();
                }
            }
        }
        assertTrue(big != null && big.getRed() > 200
                && big.getGreen() < 245, "big bg " + big);
        assertFalse(small != null && small.equals(big),
                "small must differ: " + small);
        String xlsx = formatText(def,
                List.of(row("Bút bi", "100000"),
                        row("Bút bi", "200000")),
                Map.of(), "XLSX");
        assertTrue(xlsx.contains("300000"), xlsx);
    }

    // ---------------- 3 carry-forward ----------------

    @Test
    void carryForwardThreePagesOracle() throws Exception {
        Map<String, Object> def = baseDef("parity28b-carry");
        Map<String, Object> amount = col("amount", "Thành tiền",
                50, moneyFooter());
        Map<String, Object> t = tableEl("bang", List.of(
                col("itemName", "Tên hàng", 90, Map.of()), amount),
                "TỔNG CỘNG");
        spec(t).put("carryForward", Map.of(
                "pageTotal", true, "broughtForward", true,
                "columnKeys", List.of("amount")));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 6, List.of(t)),
                band("pf", "PAGE_FOOTER", null, 8, List.of(
                        el("pn", "PAGE_NUMBER", 150, 0, 36, 6,
                                Map.of())))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 140; i++) {
            rows.add(row("Dòng " + i, "1000"));
        }
        JasperPrint print = renderer.fill(def, rows, Map.of(),
                Set.of(), Map.of());
        assertTrue(print.getPages().size() >= 3,
                "pages=" + print.getPages().size());
        long running = 0;
        for (int page = 0; page < print.getPages().size();
                page++) {
            List<JRPrintText> texts = pageTexts(print, page);
            String joined = join(texts);
            assertTrue(joined.contains("Tên hàng"),
                    "header repeat p" + page);
            if (page > 0) {
                assertTrue(joined.contains("Mang sang"),
                        "brought label p" + page + ": " + joined);
                assertTrue(joined.contains(fmt(running)),
                        "brought value p" + page + " expect "
                                + fmt(running) + ": " + joined);
            }
            if (page < print.getPages().size() - 1) {
                assertTrue(joined.contains("Cộng cuối trang"),
                        "page total label p" + page);
            }
            // rows on this page: count "Dòng N" occurrences
            long pageRows = texts.stream()
                    .filter(x -> x.getFullText() != null
                            && x.getFullText().startsWith("Dòng "))
                    .count();
            running += pageRows * 1000;
            if (page < print.getPages().size() - 1) {
                assertTrue(joined.contains(fmt(running)),
                        "page total p" + page + " expect "
                                + fmt(running) + ": " + joined);
            }
        }
        assertEquals(140000, running);
        String last = join(pageTexts(print,
                print.getPages().size() - 1));
        assertTrue(last.contains("140.000"), last);
    }

    // ---------------- 4 conditional style ----------------

    @Test
    void conditionalStyleOnlyMatchingRows() throws Exception {
        Map<String, Object> def = baseDef("parity28b-cond");
        Map<String, Object> amount = col("amount", "Thành tiền",
                50, moneyFooter());
        amount.put("conditionalStyle", Map.of(
                "expression", Map.of("kind", "BINARY",
                        "operator", "GT",
                        "args", List.of(fld("amount"),
                                Map.of("kind", "LITERAL",
                                        "value", 150000))),
                "style", Map.of("backgroundColor", "#FCE8E6",
                        "color", "#B3261E", "bold", true)));
        Map<String, Object> t = tableEl("bang", List.of(
                col("itemName", "Tên hàng", 90, Map.of()), amount),
                "TỔNG");
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 6, List.of(t))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        JasperPrint print = renderer.fill(def,
                List.of(row("Nhỏ", "100000"),
                        row("Lớn", "200000")),
                Map.of(), Set.of(), Map.of());
        Map<String, java.awt.Color> byText = new LinkedHashMap<>();
        for (JRPrintText text : pageTexts(print, 0)) {
            if (text.getFullText() != null
                    && (text.getFullText().contains("100.000")
                    || text.getFullText().contains("200.000"))) {
                byText.put(text.getFullText().trim(),
                        text.getBackcolor());
            }
        }
        assertEquals(2, byText.size(), byText.toString());
        java.awt.Color small = byText.get("100.000");
        java.awt.Color big = byText.get("200.000");
        assertTrue(big != null && big.getRed() > 200
                && big.getGreen() < 245, "big bg " + big);
        assertFalse(small != null && small.equals(big),
                "small must differ");
        // outside allowlist fails closed
        Map<String, Object> bad = baseDef("parity28b-cond-bad");
        Map<String, Object> badAmount = col("amount",
                "Thành tiền", 50, moneyFooter());
        badAmount.put("conditionalStyle", Map.of(
                "expression", Map.of("kind", "FUNCTION",
                        "function", "SYSTEM_EXEC",
                        "args", List.of(fld("amount"))),
                "style", Map.of("bold", true)));
        bad.put("bands", List.of(band("detail", "DETAIL", null, 6,
                List.of(tableEl("bang", List.of(
                        col("itemName", "Tên", 90, Map.of()),
                        badAmount), "TỔNG")))));
        assertFalse(validator.validate(bad).isEmpty(),
                "unknown function must fail closed");
    }

    @Test
    void conditionalStylesApprovedGreenRejectedRedFooterBottom()
            throws Exception {
        Map<String, Object> def = baseDef("r87-cond-multi");
        Map<String, Object> status = col("itemName",
                "Trạng thái", 70, Map.of());
        status.put("conditionalStyles", List.of(
                Map.of("expression", Map.of("kind", "BINARY",
                        "operator", "EQ", "args", List.of(
                                fld("itemName"),
                                Map.of("kind", "LITERAL",
                                        "value", "APPROVED"))),
                        "style", Map.of(
                                "backgroundColor", "#E6F4EA",
                                "color", "#137333",
                                "bold", true)),
                Map.of("expression", Map.of("kind", "BINARY",
                        "operator", "EQ", "args", List.of(
                                fld("itemName"),
                                Map.of("kind", "LITERAL",
                                        "value", "REJECTED"))),
                        "style", Map.of(
                                "backgroundColor", "#FCE8E6",
                                "color", "#B3261E",
                                "bold", true))));
        Map<String, Object> t = tableEl("bang", List.of(status,
                col("amount", "Số tiền", 50, moneyFooter())),
                "TỔNG");
        spec(t).put("style", Map.of(
                "headerBackgroundColor", "#0f766e",
                "headerColor", "#ffffff",
                "borderPreset", "GRID", "zebra", true));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 6, List.of(t)),
                band("pageFooter", "PAGE_FOOTER", null, 8,
                        List.of(el("foot", "TEXT", 0, 1, 80, 6,
                                Map.of("text",
                                        "R87 — Trang")),
                                el("pageNo", "PAGE_NUMBER",
                                        150, 1, 25, 6,
                                        Map.of())))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("APPROVED", "100000"));
        rows.add(row("REJECTED", "200000"));
        for (int i = 0; i < 80; i++) {
            rows.add(row(i % 2 == 0 ? "APPROVED" : "REJECTED",
                    "1000"));
        }
        JasperPrint print = renderer.fill(def, rows, Map.of(),
                Set.of(), Map.of());
        assertTrue(print.getPages().size() >= 2,
                "multi-page no group");
        Map<String, java.awt.Color> bg = new LinkedHashMap<>();
        Map<String, java.awt.Color> fg = new LinkedHashMap<>();
        for (JRPrintText text : pageTexts(print, 0)) {
            String value = text.getFullText() == null ? ""
                    : text.getFullText().trim();
            if ((value.equals("APPROVED")
                    || value.equals("REJECTED"))
                    && !bg.containsKey(value)) {
                bg.put(value, text.getBackcolor());
                fg.put(value, text.getForecolor());
            }
            if (value.equals("Trạng thái")) {
                assertEquals(15, text.getBackcolor().getRed());
                assertEquals(118, text.getBackcolor().getGreen());
            }
        }
        assertEquals(230, bg.get("APPROVED").getRed());
        assertEquals(244, bg.get("APPROVED").getGreen());
        assertEquals(19, fg.get("APPROVED").getRed());
        assertEquals(252, bg.get("REJECTED").getRed());
        assertEquals(179, fg.get("REJECTED").getRed());
        for (int page = 0; page < print.getPages().size();
                page++) {
            boolean footerBottom = pageTexts(print, page).stream()
                    .anyMatch(text -> text.getFullText() != null
                            && text.getFullText()
                                    .contains("R87 — Trang")
                            && text.getY() > 760);
            assertTrue(footerBottom,
                    "footer bottom page " + page);
        }
    }

    // ---------------- 5 tokenPolicy ----------------

    @Test
    void tokenPolicySixtyCharTokenAllModes() throws Exception {
        String token = "A".repeat(60);
        for (String mode : List.of("EXPAND_COLUMN", "SCALE_FONT",
                "BREAK_TOKEN")) {
            Map<String, Object> def = baseDef(
                    "parity28b-token-" + mode);
            Map<String, Object> code = col("itemName", "Mã",
                    40, Map.of());
            code.put("tokenPolicy", mode);
            Map<String, Object> t = tableEl("bang", List.of(
                    code,
                    col("amount", "Thành tiền", 50,
                            moneyFooter())), "TỔNG");
            def.put("bands", List.of(titleBand(),
                    band("detail", "DETAIL", null, 6,
                            List.of(t))));
            assertTrue(validator.validate(def).isEmpty(),
                    mode + validator.validate(def));
            String pdf = formatText(def,
                    List.of(row(token, "1000")), Map.of(), "PDF");
            String squashed = pdf.replaceAll("[\\s\\u200b]", "");
            assertTrue(squashed.contains(token),
                    mode + " token intact: " + pdf);
            assertFalse(pdf.contains("…"), mode + " no ellipsis");
        }
    }

    // ---------------- 6 child-lines ----------------

    @Test
    void childLinesMasterTotalsAllFormats() throws Exception {
        Map<String, Object> def = baseDef("parity28b-child");
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("fields", List.of(
                field("invoiceNo", "STRING"),
                field("customer", "STRING")));
        dataset.put("sort", List.of(Map.of(
                "field", "invoiceNo", "direction", "ASC")));
        dataset.put("detail", Map.of(
                "childField", "lines",
                "fields", List.of(field("itemName", "STRING"),
                        field("amount", "MONEY"))));
        def.put("dataset", dataset);
        def.put("groups", List.of(Map.of(
                "key", "byInvoice", "field", "invoiceNo",
                "displayMode", "MASTER_DETAIL")));
        Map<String, Object> amount = col("amount", "Thành tiền",
                50, Map.of("align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount")));
        Map<String, Object> t = tableEl("bang", List.of(
                col("invoiceNo", "Số hoá đơn", 40, Map.of()),
                col("itemName", "Tên hàng", 60, Map.of()),
                amount), "TỔNG CỘNG");
        spec(t).put("groupFooterLabel", Map.of(
                "text", "Cộng hoá đơn", "colSpan", 2,
                "align", "RIGHT"));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 6, List.of(t))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        // resolver-flattened shape: master fields repeat per line
        List<Map<String, Object>> rows = List.of(
                line("HD-1", "Bút", "100000"),
                line("HD-1", "Giấy", "200000"),
                line("HD-2", "Mực", "50000"));
        for (String format : List.of("PDF", "XLSX", "DOCX")) {
            String text = formatText(def, rows, Map.of(), format);
            assertTrue(text.contains("HD-1"), format);
            assertTrue(text.contains("300.000")
                    || text.contains("300000"),
                    format + " HD-1 total: " + text);
            assertTrue(text.contains("350.000")
                    || text.contains("350000"),
                    format + " grand: " + text);
        }
    }

    // ---------------- validator fail-closed ----------------

    @Test
    void validatorRejectsBadSemantics() {
        Map<String, Object> def = baseDef("parity28b-bad");
        Map<String, Object> t = tableEl("bang", List.of(
                col("itemName", "Tên", 90, Map.of()),
                col("amount", "Tiền", 50, moneyFooter())),
                "TỔNG");
        spec(t).put("carryForward", Map.of(
                "pageTotal", true,
                "columnKeys", List.of("itemName")));
        def.put("bands", List.of(
                band("detail", "DETAIL", null, 6, List.of(t))));
        assertFalse(validator.validate(def).isEmpty(),
                "carry on first/text column refused");
        Map<String, Object> def2 = baseDef("parity28b-bad2");
        Map<String, Object> code = col("itemName", "Mã", 40,
                Map.of());
        code.put("tokenPolicy", "CUT_SILENTLY");
        def2.put("bands", List.of(band("detail", "DETAIL", null,
                6, List.of(tableEl("bang", List.of(code,
                        col("amount", "Tiền", 50,
                                moneyFooter())), "TỔNG")))));
        assertFalse(validator.validate(def2).isEmpty(),
                "unknown tokenPolicy refused");
    }

    // ---------------- fixtures/helpers ----------------

    private String formatText(Map<String, Object> def,
            List<Map<String, Object>> rows,
            Map<String, JasperReportRenderer.TableInput> tables,
            String format) throws Exception {
        byte[] bytes = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.valueOf(format),
                false, Set.of(), Map.of(), tables);
        if ("PDF".equals(format)) {
            PdfReader reader = new PdfReader(bytes);
            PdfTextExtractor extractor =
                    new PdfTextExtractor(reader);
            StringBuilder out = new StringBuilder();
            for (int i = 1; i <= reader.getNumberOfPages(); i++) {
                out.append(extractor.getTextFromPage(i))
                        .append('\n');
            }
            reader.close();
            return out.toString();
        }
        StringBuilder out = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(bytes))) {
            var entry = in.getNextEntry();
            while (entry != null) {
                if (entry.getName().endsWith(".xml")) {
                    out.append(new String(in.readAllBytes(),
                            StandardCharsets.UTF_8)).append('\n');
                }
                entry = in.getNextEntry();
            }
        }
        return out.toString();
    }

    private static List<JRPrintText> pageTexts(JasperPrint print,
            int page) {
        List<JRPrintText> out = new ArrayList<>();
        collect(print.getPages().get(page).getElements(), out);
        return out;
    }

    private static void collect(List<JRPrintElement> elements,
            List<JRPrintText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(text);
            } else if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    private static String join(List<JRPrintText> texts) {
        StringBuilder out = new StringBuilder();
        for (JRPrintText text : texts) {
            if (text.getFullText() != null) {
                out.append(text.getFullText()).append(" | ");
            }
        }
        return out.toString();
    }

    private static String fmt(long value) {
        return String.format(java.util.Locale.forLanguageTag(
                "vi-VN"), "%,d", value).replace(',', '.');
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> spec(
            Map<String, Object> tableElement) {
        return (Map<String, Object>) tableElement.get("table");
    }

    private static Map<String, Object> fld(String key) {
        return Map.of("kind", "FIELD", "ref", key);
    }

    private static Map<String, Object> sum(String key) {
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(fld(key)));
    }

    private static Map<String, Object> moneyFooter() {
        return Map.of("align", "RIGHT", "format", "#,##0",
                "footerExpression", sum("amount"));
    }

    private static Map<String, Object> field(String key,
            String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String kind,
            double x, double y, double w, double h,
            Map<String, Object> props) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", kind);
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(w));
        element.put("height", mm(h));
        element.putAll(props);
        return element;
    }

    private static Map<String, Object> band(String key,
            String kind, String groupKey, double height,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", kind);
        if (groupKey != null) {
            band.put("groupKey", groupKey);
        }
        band.put("height", mm(height));
        band.put("elements", elements);
        return band;
    }

    private static Map<String, Object> col(String key,
            String label, double width,
            Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", fld(key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> tableEl(String key,
            List<Map<String, Object>> columns, String footer) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", footer,
                "colSpan", Math.max(1, columns.size() - 1),
                "align", "RIGHT"));
        table.put("columns", new ArrayList<>(columns));
        Map<String, Object> element = el(key, "TABLE", 0, 0,
                186, 6, Map.of());
        element.put("table", table);
        return element;
    }

    private static Map<String, Object> titleBand() {
        return band("title", "TITLE", null, 10, List.of(
                el("doc", "TEXT", 0, 0, 186, 7,
                        Map.of("text", "BẢNG KÊ"))));
    }

    private static Map<String, Object> baseDef(String key) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", key);
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                field("itemName", "STRING"),
                field("amount", "MONEY")));
        def.put("dataset", dataset);
        return def;
    }

    private static Map<String, Object> row(String item,
            String amount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("itemName", item);
        row.put("amount", bd(amount));
        return row;
    }

    private static Map<String, Object> line(String invoice,
            String item, String amount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("invoiceNo", invoice);
        row.put("customer", "Khách " + invoice);
        row.put("itemName", item);
        row.put("amount", bd(amount));
        return row;
    }
}
