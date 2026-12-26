package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportContentProfile;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportTableLayout;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Money-width regression (2026-12-26): a Pageless A5 VAT invoice
 * showed Thành tiền as 85.000.... / 6.300.0... / -2.000.... — the
 * authored money columns were narrower than their formatted
 * detail, group-subtotal and grand-total values, the solver cap
 * (authored x 1.35) stopped expansion below the measured content,
 * no width was reclaimed from the wrapping text column, and the
 * shortfall was silent (scale-font in PDF, ellipsis in Pageless).
 *
 * Oracle: many customer groups (null/blank/long/negative/zero/
 * 85.000.000/525.000.000, grand total over one billion) — the
 * content solver expands money columns to their measured
 * detail+group+grand+header width whenever the table can fund
 * it, reclaims from wrapping text on a tight A5, and otherwise
 * emits a CONTENT_UNDERFUNDED warning instead of silently
 * ellipsising. PDF/XLSX/DOCX parse back with every money tail.
 */
class ReportMoneyWidth20261226Test {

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

    private static Map<String, Object> sum(String ref) {
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(fld(ref)));
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> expression,
            Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", expression);
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> moneyCol(String key,
            String label, double width) {
        return col(key, label, width, fld(key), Map.of(
                "align", "RIGHT", "format", "#,##0",
                "footerExpression", sum(key),
                "groupFooterExpression", sum(key)));
    }

    /** Wizard-narrow authored widths: money 18/16/16mm cannot
     *  hold 85.000.000 (21mm) let alone a billion grand total. */
    private static Map<String, Object> definition(String page,
            double tableWidthMm) {
        return definition(page, tableWidthMm, 40);
    }

    private static Map<String, Object> definition(String page,
            double tableWidthMm, double itemWidthMm) {
        List<Map<String, Object>> columns = List.of(
                col("itemName", "Tên hàng", itemWidthMm,
                        fld("itemName"),
                        Map.of()),
                col("qty", "Số lượng", 14, fld("qty"), Map.of(
                        "align", "RIGHT", "format", "#,##0.##")),
                col("unitPrice", "Đơn giá", 20, fld("unitPrice"),
                        Map.of("align", "RIGHT",
                                "format", "#,##0")),
                moneyCol("amount", "Thành tiền", 18),
                moneyCol("vatAmount", "Tiền thuế", 16),
                moneyCol("totalWithVat", "Tổng cộng", 16));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("widthMode", "CONTENT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 3, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng nhóm",
                "colSpan", 3, "align", "RIGHT"));
        table.put("columns", columns);
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", "lines");
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(tableWidthMm));
        element.put("height", mm(6));
        element.put("table", table);

        Map<String, Object> title = band("title", "TITLE", null, 8,
                List.of(textEl("titleText", "HOÁ ĐƠN GTGT",
                        tableWidthMm)));
        Map<String, Object> groupHeader = band("groupHeader",
                "GROUP_HEADER", "byCustomer", 7,
                List.of(textEl("customerText",
                        "Khách hàng: {{customer}}", tableWidthMm)));
        Map<String, Object> detail = band("detail", "DETAIL", null,
                30, List.of(element));

        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("layout", Map.of("version", 2, "mode", "FLOW"));
        def.put("key", "hoa-don-gtgt-money-width");
        def.put("name", "Hoá đơn GTGT");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", page,
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale_line", "maxRows", 10000,
                "sort", List.of(Map.of("field", "customer",
                        "direction", "ASC")),
                "fields", List.of(
                        field("customer", "Khách hàng", "STRING"),
                        field("itemName", "Tên hàng", "STRING"),
                        field("qty", "Số lượng", "NUMBER"),
                        field("unitPrice", "Đơn giá", "MONEY"),
                        field("amount", "Thành tiền", "MONEY"),
                        field("vatAmount", "Tiền thuế", "MONEY"),
                        field("totalWithVat", "Tổng cộng",
                                "MONEY"))));
        def.put("groups", List.of(Map.of("key", "byCustomer",
                "field", "customer", "repeatHeader", true,
                "pageBreakPolicy", "CONTINUOUS")));
        def.put("bands", List.of(title, groupHeader, detail));
        return def;
    }

    private static Map<String, Object> field(String key,
            String label, String type) {
        return Map.of("key", key, "label", label, "type", type);
    }

    private static Map<String, Object> textEl(String key,
            String text, double widthMm) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", "TEXT");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(widthMm));
        element.put("height", mm(7));
        element.put("text", text);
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

    private static Map<String, Object> row(String customer,
            String item, long qty, long price, long amount,
            long vat) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("customer", customer);
        row.put("itemName", item);
        row.put("qty", BigDecimal.valueOf(qty));
        row.put("unitPrice", BigDecimal.valueOf(price));
        row.put("amount", BigDecimal.valueOf(amount));
        row.put("vatAmount", BigDecimal.valueOf(vat));
        row.put("totalWithVat", BigDecimal.valueOf(amount + vat));
        return row;
    }

    /** Seven customer groups: normal, large, null, blank,
     *  negative, near-zero and billion-scale. */
    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("Công ty An Phát",
                "Gạch ốp lát 60x60 men bóng chống trơn trượt cao "
                        + "cấp màu ghi sáng vân đá tự nhiên hộp 4 viên",
                10, 8_500_000, 85_000_000, 6_300_000));
        rows.add(row("Công ty An Phát", "Điều chỉnh giảm giá",
                -1, 2_000_000, -2_000_000, -160_000));
        rows.add(row("Công ty Cổ phần Thương mại Dịch vụ Xuất "
                        + "nhập khẩu Vật liệu xây dựng và Nội thất "
                        + "Sài Gòn — Chi nhánh Hà Nội",
                "Thiết bị điện công nghiệp nguyên bộ", 1,
                525_000_000, 525_000_000, 42_000_000));
        rows.add(row(null, "Hàng chưa gắn khách", 3, 4_115_226,
                12_345_678, 987_654));
        rows.add(row("", "Dòng khách rỗng", 1, 1_234_000, 1_234_000, 98_720));
        rows.add(row("Khách hàng trả lại hàng",
                "Hàng trả lại theo biên bản", -2, 22_839_450,
                -45_678_900, -3_654_312));
        rows.add(row("Khách lẻ", "Phụ kiện nhỏ", 1, 999, 999, 80));
        rows.add(row("Tập đoàn Xây dựng Miền Trung",
                "Hợp đồng cung cấp vật liệu đợt một", 2,
                300_000_000, 600_000_000, 48_000_000));
        return rows;
    }

    private static String fmt(BigDecimal value) {
        return new DecimalFormat("#,##0",
                DecimalFormatSymbols.getInstance(
                        Locale.forLanguageTag("vi-VN")))
                .format(value);
    }

    private static BigDecimal total(List<Map<String, Object>> rows,
            String key) {
        return rows.stream()
                .map(r -> (BigDecimal) r.get(key))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableOf(
            Map<String, Object> def) {
        return (Map<String, Object>) tableElementOf(def)
                .get("table");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableElementOf(
            Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> el : (List<Map<String, Object>>)
                    band.getOrDefault("elements", List.of())) {
                if ("TABLE".equals(el.get("type"))) {
                    return el;
                }
            }
        }
        throw new IllegalStateException("no table");
    }

    @SuppressWarnings("unchecked")
    private static ReportTableLayout.Parsed solve(
            Map<String, Object> def,
            List<Map<String, Object>> rows) {
        Map<String, Object> element = tableElementOf(def);
        Map<String, ReportContentProfile.ColumnContent> profile =
                ReportContentProfile.profile(def, rows, Set.of())
                        .getOrDefault(
                                String.valueOf(element.get("key")),
                                Map.of());
        List<Map<String, Object>> fields =
                (List<Map<String, Object>>) ((Map<String, Object>)
                        def.get("dataset")).get("fields");
        return ReportTableLayout.parse(element, fields, 273, 0, 0,
                profile);
    }

    private static Map<String, Double> widths(
            ReportTableLayout.Parsed parsed) {
        Map<String, Double> widths = new LinkedHashMap<>();
        parsed.result().leaves().forEach(
                leaf -> widths.put(leaf.key(), leaf.widthMm()));
        return widths;
    }

    private static boolean underfunded(
            ReportTableLayout.Parsed parsed) {
        return parsed.result().diagnostics().stream()
                .anyMatch(d -> "CONTENT_UNDERFUNDED"
                        .equals(d.code()) && !d.error());
    }

    @Test
    void a4MoneyExpandsToMeasuredDetailGroupGrandAndHeader() {
        Map<String, Object> def = definition("A4", 186, 102);
        List<Map<String, Object>> rows = rows();
        assertTrue(total(rows, "amount")
                .compareTo(BigDecimal.valueOf(1_000_000_000L)) > 0,
                "grand amount over one billion: "
                        + total(rows, "amount"));
        Map<String, ReportContentProfile.ColumnContent> profile =
                ReportContentProfile.profile(def, rows, Set.of())
                        .get("lines");
        ReportTableLayout.Parsed parsed = solve(def, rows);
        Map<String, Double> widths = widths(parsed);
        double sum = widths.values().stream()
                .mapToDouble(Double::doubleValue).sum();
        assertTrue(sum <= 186.01, "total fits usable: " + widths);
        for (String key : List.of("amount", "vatAmount",
                "totalWithVat")) {
            assertTrue(widths.get(key)
                            >= profile.get(key).desiredMm() - 0.11,
                    key + " width " + widths.get(key)
                            + " below measured desired "
                            + profile.get(key).desiredMm()
                            + " (detail+group+grand+header): "
                            + widths);
        }
        assertTrue(widths.get("amount") > 18 * 1.35,
                "authored x1.35 cap no longer binds: " + widths);
        assertFalse(underfunded(parsed),
                "funded table warns nothing: "
                        + parsed.result().diagnostics());
    }

    @Test
    void a5TightTableReclaimsFromTextAndWarnsInsteadOfEllipsis() {
        Map<String, Object> def = definition("A5", 124);
        ReportTableLayout.Parsed parsed = solve(def, rows());
        Map<String, Double> widths = widths(parsed);
        double sum = widths.values().stream()
                .mapToDouble(Double::doubleValue).sum();
        assertTrue(sum <= 124.01, "A5 total fits usable: " + widths);
        assertTrue(widths.get("amount") > 22,
                "Thành tiền reclaimed past 85.000.000 width: "
                        + widths);
        assertTrue(widths.get("vatAmount") > 16,
                "Tiền thuế expanded past authored: " + widths);
        assertTrue(widths.get("totalWithVat") > 16,
                "Tổng cộng expanded past authored: " + widths);
        assertTrue(widths.get("itemName") >= 21.9,
                "wrapping text keeps its keep-bound: " + widths);
        assertTrue(underfunded(parsed),
                "infeasible A5 warns, never silent ellipsis: "
                        + parsed.result().diagnostics());
    }

    @Test
    void authoredAndFixedWidthsStandButWarn() {
        Map<String, Object> authored = definition("A5", 124);
        tableOf(authored).put("widthMode", "AUTHORED");
        ReportTableLayout.Parsed authoredParsed =
                solve(authored, rows());
        assertEquals(18, widths(authoredParsed).get("amount"), 0.01,
                "AUTHORED geometry stands: "
                        + widths(authoredParsed));
        assertTrue(underfunded(authoredParsed),
                "AUTHORED narrow money warns: "
                        + authoredParsed.result().diagnostics());

        Map<String, Object> fixed = definition("A4", 186);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns =
                (List<Map<String, Object>>) tableOf(fixed)
                        .get("columns");
        columns.stream()
                .filter(c -> "amount".equals(c.get("key")))
                .forEach(c -> c.put("fixed", true));
        ReportTableLayout.Parsed fixedParsed = solve(fixed, rows());
        assertEquals(18, widths(fixedParsed).get("amount"), 0.01,
                "fixed geometry stands: " + widths(fixedParsed));
        assertTrue(underfunded(fixedParsed),
                "fixed narrow money warns: "
                        + fixedParsed.result().diagnostics());
    }

    @Test
    void validatorRefusesEllipsisOnMoneyFieldWithoutFormat() {
        Map<String, Object> def = definition("A5", 124);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns =
                (List<Map<String, Object>>) tableOf(def)
                        .get("columns");
        columns.stream()
                .filter(c -> "amount".equals(c.get("key")))
                .forEach(c -> {
                    c.remove("format");
                    c.put("wrapMode", "ELLIPSIS");
                });
        assertTrue(validator.validate(def).stream().anyMatch(e ->
                        "REPORT_TABLE_WRAP_FORMAT".equals(e.code())),
                "money ELLIPSIS refused even without format: "
                        + validator.validate(def));
    }

    @Test
    void computedAndDynamicMoneyColumnsExpand() {
        // Computed qty x unitPrice, no bound field, narrow authored.
        Map<String, Object> def = definition("A4", 186, 102);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns = new ArrayList<>(
                (List<Map<String, Object>>) tableOf(def)
                        .get("columns"));
        columns.removeIf(c -> "amount".equals(c.get("key")));
        columns.add(3, col("calc", "Thành tiền", 18,
                Map.of("kind", "BINARY", "operator", "MULTIPLY",
                        "args", List.of(fld("qty"),
                                fld("unitPrice"))),
                Map.of("align", "RIGHT", "format", "#,##0")));
        tableOf(def).put("columns", columns);
        Map<String, Double> calcWidths = widths(solve(def, rows()));
        double calcDesired = ReportContentProfile
                .profile(def, rows(), Set.of()).get("lines")
                .get("calc").desiredMm();
        assertTrue(calcWidths.get("calc") >= calcDesired - 0.11,
                "computed money expands: " + calcWidths);

        // Dynamic template: the expanded MONEY leaf profiles and
        // expands by its own field, not the template width.
        Map<String, Object> dyn = definition("A4", 186);
        Map<String, Object> dynamic = new LinkedHashMap<>();
        dynamic.put("key", "dyn");
        dynamic.put("label", "Động");
        dynamic.put("width", mm(18));
        dynamic.put("dynamic", true);
        dynamic.put("expression",
                Map.of("kind", "FIELD", "ref", "*"));
        tableOf(dyn).put("columns", List.of(
                col("itemName", "Tên hàng", 40, fld("itemName"),
                        Map.of()),
                dynamic));
        Map<String, Double> dynWidths = widths(solve(dyn, rows()));
        assertTrue(dynWidths.getOrDefault("amount", 0.0) > 22,
                "dynamic money leaf expands: " + dynWidths);
    }

    @Test
    void extremeMoneyScalesWithWarningAndKeepsTextColumn()
            throws Exception {
        Map<String, Object> def = definition("A5", 124);
        List<Map<String, Object>> rows = List.of(row(
                "Khách cực đoan", "Hàng giá trị cực lớn", 1,
                987_654_321L, 987_653_333_345_679L,
                79_012_266_667_654L));
        ReportTableLayout.Parsed parsed = solve(def, rows);
        Map<String, Double> widths = widths(parsed);
        assertTrue(widths.get("itemName") >= 21.9,
                "one extreme master does not crush text: "
                        + widths);
        assertTrue(underfunded(parsed),
                "extreme money warns scale-font: "
                        + parsed.result().diagnostics());
        JasperPrint print = renderer.fill(def, rows, Map.of());
        String all = printText(print);
        assertTrue(all.contains("987.653.333.345.679"),
                "extreme tail prints whole:\n" + all);
    }

    @Test
    void exportsParseBackEveryMoneyTailWithSharedGeometry()
            throws Exception {
        Map<String, Object> def = definition("A5", 124);
        List<Map<String, Object>> rows = rows();
        List<String> needles = List.of(
                "85.000.000", "6.300.000", "-2.000.000",
                "525.000.000", "83.000.000",
                fmt(total(rows, "amount")),
                fmt(total(rows, "vatAmount")),
                fmt(total(rows, "totalWithVat")));

        JasperPrint print = renderer.fill(def, rows, Map.of());
        String all = printText(print);
        for (String needle : needles) {
            assertTrue(all.contains(needle),
                    "print missing " + needle + "\n" + all);
        }
        assertFalse(all.contains("85.000…")
                        || all.contains("85.000...."),
                "no money ellipsis in print:\n" + all);
        // Cộng nhóm carries the customer name; null+blank merge
        // into one empty group with one combined subtotal
        // (12.345.678 + 1.234.000), not two same-labelled groups.
        assertTrue(all.contains("Cộng nhóm Công ty An Phát"),
                "group subtotal names its customer:\n" + all);
        assertTrue(all.contains("13.579.678"),
                "merged empty-group subtotal:\n" + all);
        assertEquals(1, all.split(
                        "Cộng nhóm \\(Không có giá trị\\)", -1)
                        .length - 1,
                "one empty-group subtotal label:\n" + all);

        // Header, detail, group footer and grand footer share the
        // one solved amount geometry; header cells share height.
        JRPrintText header = textByKey(print, "thead:amount");
        JRPrintText detail = textByKey(print, "detail:amount");
        JRPrintText groupFooter = texts(print).stream()
                .filter(t -> t.getKey() != null
                        && t.getKey().startsWith("gsubtotal:")
                        && t.getKey().endsWith(":amount"))
                .findFirst().orElseThrow();
        JRPrintText footer = textByKey(print, "tfoot:amount");
        for (JRPrintText cell : List.of(detail, groupFooter,
                footer)) {
            assertEquals(header.getX(), cell.getX(), 1,
                    "shared amount x: " + cell.getKey());
            assertEquals(header.getWidth(), cell.getWidth(), 1,
                    "shared amount width: " + cell.getKey());
        }
        int headerHeight = header.getHeight();
        for (String key : List.of("itemName", "qty", "unitPrice",
                "vatAmount", "totalWithVat")) {
            assertEquals(headerHeight,
                    textByKey(print, "thead:" + key).getHeight(), 1,
                    "one header row height: " + key);
        }

        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        byte[] xlsx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.XLSX);
        byte[] docx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.DOCX);
        evidence("money-width-a5.pdf", pdf);
        evidence("money-width-a5.xlsx", xlsx);
        evidence("money-width-a5.docx", docx);

        String pdfText = pdfText(pdf);
        for (String needle : needles) {
            assertTrue(pdfText.contains(needle),
                    "PDF missing " + needle + "\n" + pdfText);
        }
        assertFalse(pdfText.contains("85.000…"), pdfText);

        String xlsxAll = zipText(xlsx);
        // XLSX money cells are numeric (<v>8.5E7</v>), not
        // formatted text: parse the values back and compare
        // numerically so a lost tail cannot hide in formatting.
        java.util.Set<BigDecimal> xlsxNumbers =
                new java.util.HashSet<>();
        var valueMatcher = java.util.regex.Pattern
                .compile("<v>([^<]+)</v>").matcher(xlsxAll);
        while (valueMatcher.find()) {
            try {
                xlsxNumbers.add(new BigDecimal(
                        valueMatcher.group(1))
                        .stripTrailingZeros());
            } catch (NumberFormatException ignored) {
                // Non-numeric <v> payloads are not money cells.
            }
        }
        for (BigDecimal needle : List.of(
                BigDecimal.valueOf(85_000_000),
                BigDecimal.valueOf(525_000_000),
                BigDecimal.valueOf(83_000_000),
                total(rows, "amount"),
                total(rows, "totalWithVat"))) {
            assertTrue(xlsxNumbers.contains(
                            needle.stripTrailingZeros()),
                    "XLSX missing numeric " + needle + " in "
                            + xlsxNumbers);
        }
        assertFalse(xlsxAll.contains("85.000…"), "XLSX ellipsis");

        String docxAll = zipText(docx);
        for (String needle : needles) {
            assertTrue(docxAll.contains(needle)
                            || docxAll.contains(needle.replace(".",
                                    "")),
                    "DOCX missing " + needle);
        }
        assertFalse(docxAll.contains("85.000…"), "DOCX ellipsis");
    }

    @Test
    void qaDecimalGrandTotalFundsAtFullFontSize() throws Exception {
        // QA baseline oracle: decimal money (typeRef money is
        // refused at publish, so decimal NUMBER + #,##0.##),
        // grand 2.423.783.999,75 / tax 131.519.387,05.
        Map<String, Object> def = definition("A4", 186, 102);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns =
                (List<Map<String, Object>>) tableOf(def)
                        .get("columns");
        columns.forEach(c -> {
            if (List.of("amount", "vatAmount", "totalWithVat")
                    .contains(c.get("key"))) {
                c.put("format", "#,##0.##");
            }
        });
        List<Map<String, Object>> rows = List.of(
                decRow("CTCP Đầu tư và Phát triển Công nghệ Số "
                                + "Việt Nam — Chi nhánh Hà Nội",
                        "1125500000.50", "57540000.04"),
                decRow("Công ty TNHH MTV TM DV XNK Cường Thịnh Phát",
                        "525000000", "52500000"),
                decRow("Công ty TNHH Thương mại An Phát",
                        "773283999.25", "21479387.01"));
        Map<String, Double> widths = widths(solve(def, rows));
        double desired = ReportContentProfile
                .profile(def, rows, Set.of()).get("lines")
                .get("amount").desiredMm();
        assertTrue(widths.get("amount") >= desired - 0.11,
                "decimal grand total funded full-size: width "
                        + widths.get("amount") + " desired "
                        + desired + " " + widths);
        String all = printText(renderer.fill(def, rows, Map.of()));
        assertTrue(all.contains("2.423.783.999,75"),
                "decimal grand total whole:\n" + all);
        assertTrue(all.contains("131.519.387,05"),
                "decimal tax total whole:\n" + all);
        assertTrue(all.contains("1.125.500.000,5"),
                "decimal group subtotal whole:\n" + all);
    }

    private static Map<String, Object> decRow(String customer,
            String amount, String vat) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("customer", customer);
        row.put("itemName", "Hàng hoá dịch vụ");
        row.put("qty", BigDecimal.ONE);
        row.put("unitPrice", new BigDecimal(amount));
        row.put("amount", new BigDecimal(amount));
        row.put("vatAmount", new BigDecimal(vat));
        row.put("totalWithVat",
                new BigDecimal(amount).add(new BigDecimal(vat)));
        return row;
    }

    @Test
    void plChartInSummaryStacksWithTableDetailChartRefused()
            throws Exception {
        // P&L chart+table BE contract: an aggregate CHART belongs
        // in TITLE/SUMMARY and stacks in flow order with the
        // DETAIL table (no overlap); palette placement into
        // DETAIL is refused by the validator, never rendered
        // over the table or silently swapped for sample data.
        Map<String, Object> def = plDefinition(false);
        assertTrue(validator.validate(def).isEmpty(),
                "chart in SUMMARY validates: "
                        + validator.validate(def));
        assertTrue(com.example.spike.report.domain
                        .ReportFlowLayout.diagnostics(def).stream()
                        .noneMatch(d -> "REPORT_ELEMENT_OVERLAP"
                                .equals(d.code())),
                "no chart/table overlap in flow layout");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int month = 1; month <= 12; month++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("period", "Tháng " + month + "/2026");
            row.put("revenue", BigDecimal.valueOf(
                    month == 8 ? 0 : 1_500_000_000L));
            rows.add(row);
        }
        JasperPrint print = renderer.fill(def, rows, Map.of());
        String all = printText(print);
        assertTrue(all.contains("16.500.000.000"),
                "P&L table total beside chart:\n" + all);
        long images = print.getPages().stream()
                .flatMap(page -> page.getElements().stream())
                .filter(e -> e instanceof
                        net.sf.jasperreports.engine.JRPrintImage)
                .count();
        assertTrue(images >= 1, "chart renders as image");
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        String pdfAll = pdfText(pdf);
        assertTrue(pdfAll.contains("16.500.000.000"),
                "PDF chart+table total");
        assertTrue(pdfAll.contains("Tháng 1/2026")
                        && pdfAll.contains("Tháng 12/2026"),
                "chart dataset increments every row, not only "
                        + "the last: " + pdfAll);
        evidence("money-width-pl-chart-table.pdf", pdf);

        Map<String, Object> invalid = plDefinition(true);
        assertTrue(validator.validate(invalid).stream().anyMatch(
                        e -> "REPORT_ELEMENT_PLACEMENT"
                                .equals(e.code())),
                "chart in DETAIL refused: "
                        + validator.validate(invalid));
    }

    private static Map<String, Object> plDefinition(
            boolean chartInDetail) {
        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("key", "revenueChart");
        chart.put("type", "CHART");
        chart.put("x", mm(0));
        chart.put("y", mm(0));
        chart.put("width", mm(170));
        chart.put("height", mm(70));
        chart.put("chart", Map.of("chartType", "BAR",
                "title", "Doanh thu theo kỳ",
                "categoryExpression", fld("period"),
                "valueExpression", fld("revenue")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("widthMode", "CONTENT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 1, "align", "RIGHT"));
        table.put("columns", List.of(
                col("period", "Kỳ", 60, fld("period"), Map.of()),
                col("revenue", "Doanh thu", 40, fld("revenue"),
                        Map.of("align", "RIGHT", "format", "#,##0",
                                "footerExpression",
                                sum("revenue")))));
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", "plLines");
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(186));
        element.put("height", mm(6));
        element.put("table", table);
        List<Map<String, Object>> detailElements =
                chartInDetail ? List.of(element, chart)
                        : List.of(element);
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("layout", Map.of("version", 2, "mode", "FLOW"));
        def.put("key", "ket-qua-kinh-doanh-pl");
        def.put("name", "Kết quả kinh doanh P&L");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "pl_month", "maxRows", 10000,
                "fields", List.of(
                        field("period", "Kỳ", "STRING"),
                        field("revenue", "Doanh thu", "MONEY"))));
        def.put("bands", chartInDetail
                ? List.of(band("detail", "DETAIL", null, 90,
                        detailElements))
                : List.of(
                        band("detail", "DETAIL", null, 30,
                                detailElements),
                        band("summary", "SUMMARY", null, 75,
                                List.of(chart))));
        return def;
    }


    private static List<JRPrintText> texts(JasperPrint print) {
        List<JRPrintText> out = new ArrayList<>();
        for (var page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out;
    }

    private static void collect(List<JRPrintElement> elements,
            List<JRPrintText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text
                    && text.getFullText() != null) {
                out.add(text);
            }
            if (element instanceof
                    net.sf.jasperreports.engine.JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    private static String printText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        texts(print).forEach(t -> out.append(t.getFullText())
                .append('\n'));
        return out.toString();
    }

    private static JRPrintText textByKey(JasperPrint print,
            String key) {
        return texts(print).stream()
                .filter(t -> key.equals(t.getKey()))
                .findFirst().orElseThrow(() ->
                        new AssertionError("missing cell " + key));
    }

    private static String pdfText(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(
                new ByteArrayInputStream(pdf));
        try {
            PdfTextExtractor extractor =
                    new PdfTextExtractor(reader);
            StringBuilder out = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages();
                    page++) {
                out.append(extractor.getTextFromPage(page))
                        .append('\n');
            }
            return out.toString();
        } finally {
            reader.close();
        }
    }

    private static String zipText(byte[] zip) throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            var entry = in.getNextEntry();
            while (entry != null) {
                if (entry.getName().endsWith(".xml")) {
                    out.append(new String(in.readAllBytes(),
                            StandardCharsets.UTF_8)).append('\n');
                } else {
                    in.readAllBytes();
                }
                entry = in.getNextEntry();
            }
        }
        return out.toString();
    }

    private static void evidence(String name, byte[] bytes)
            throws Exception {
        String dir = System.getProperty("report.evidence.dir");
        if (dir == null || dir.isBlank()) {
            return;
        }
        Path path = Path.of(dir);
        Files.createDirectories(path);
        Files.write(path.resolve(name), bytes);
    }
}
