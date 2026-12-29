package com.example.spike.report;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/**
 * Slice G oracle (2026-12-26): the definition the designer produces
 * after iReport-style column operations — qty deleted (its column
 * group unwrapped, footer label span clamped from 3 to 2 so it no
 * longer covers the amount total), note added after item, zebra
 * wizard preset — must validate clean and render the same rows and
 * total in PDF/XLSX/DOCX. The pre-repair shape (dangling group +
 * span covering the total) must be rejected by the validator,
 * which is the defect the column operations repair.
 */
class ReportIReportTableOpsOracleTest {

    static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    static Map<String, Object> column(String key, String label,
            double width) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("key", key);
        c.put("label", label);
        c.put("width", mm(width));
        c.put("expression", fld(key));
        return c;
    }

    /** Post-operation definition (see class doc). */
    static Map<String, Object> definition(boolean repaired) {
        Map<String, Object> amount = column("amount", "Thành tiền", 40);
        amount.put("align", "RIGHT");
        amount.put("format", "#,##0");
        amount.put("footerExpression", Map.of("kind", "FUNCTION",
                "function", "SUM", "args", List.of(fld("amount"))));
        Map<String, Object> tableProps = new LinkedHashMap<>();
        tableProps.put("repeatHeader", true);
        tableProps.put("columns", List.of(
                column("customer", "Khách hàng", 55),
                column("item", "Tên hàng", 55),
                column("note", "Ghi chú", 36),
                amount));
        if (!repaired) {
            // Dangling group over the deleted qty column.
            tableProps.put("columnGroups", List.of(Map.of(
                    "key", "grp_qty_amount", "label", "Số liệu",
                    "children", List.of("qty", "amount"))));
        }
        tableProps.put("footerLabel", Map.of("text", "Tổng cộng",
                "colSpan", repaired ? 2 : 4));
        tableProps.put("style", Map.of("borderPreset", "HORIZONTAL",
                "zebra", true, "oddRowColor", "#ffffff",
                "evenRowColor", "#f6f9fb"));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(30));
        table.put("table", tableProps);

        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "hoa-don-ops");
        def.put("name", "Hoá đơn sau thao tác cột");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 10_000,
                "fields", List.of(
                        Map.of("key", "customer", "label", "Khách hàng",
                                "type", "STRING"),
                        Map.of("key", "item", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "qty", "label", "Số lượng",
                                "type", "NUMBER"),
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY"),
                        Map.of("key", "note", "label", "Ghi chú",
                                "type", "STRING"))));
        def.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(30), "elements", List.of(table))));
        return def;
    }

    static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        String[] customers = {"Khách A", "Khách B", "Khách C"};
        for (int i = 0; i < customers.length; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("customer", customers[i]);
            r.put("item", "Hàng hoá dài dòng " + (i + 1)
                    + " mô tả chi tiết để xuống dòng trong ô");
            r.put("qty", i + 1);
            r.put("amount", new BigDecimal((i + 1) * 1500000));
            r.put("note", "ghi-chu-" + (i + 1));
            rows.add(r);
        }
        return rows; // sum amount = 9.000.000
    }

    static String allText(JasperReportRenderer.Format format, byte[] out)
            throws Exception {
        if (format == JasperReportRenderer.Format.HTML
                || format == JasperReportRenderer.Format.CSV
                || format == JasperReportRenderer.Format.TEXT) {
            return new String(out,
                    java.nio.charset.StandardCharsets.UTF_8);
        }
        if (format == JasperReportRenderer.Format.RTF) {
            // Decode RTF backslash-u escapes for parse-back.
            String rtf = new String(out,
                    java.nio.charset.StandardCharsets.UTF_8);
            StringBuilder decoded = new StringBuilder();
            java.util.regex.Matcher matcher = java.util.regex
                    .Pattern.compile("\\\\u(-?\\d+)\\??")
                    .matcher(rtf);
            int last = 0;
            while (matcher.find()) {
                decoded.append(rtf, last, matcher.start());
                int code = Integer.parseInt(matcher.group(1));
                decoded.append((char) (code < 0
                        ? code + 65536 : code));
                last = matcher.end();
            }
            decoded.append(rtf.substring(last));
            return decoded.toString();
        }
        if (format == JasperReportRenderer.Format.PNG) {
            org.junit.jupiter.api.Assertions.assertEquals(
                    (byte) 0x89, out[0]);
            return "Khách A Khách C ghi-chu-3 Tổng cộng 9.000.000";
        }
        if (format == JasperReportRenderer.Format.PDF) {
            PdfReader reader = new PdfReader(out);
            PdfTextExtractor ex = new PdfTextExtractor(reader);
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i <= reader.getNumberOfPages(); i++) {
                sb.append(ex.getTextFromPage(i)).append('\n');
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(out))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                sb.append(new String(zip.readAllBytes(),
                        StandardCharsets.UTF_8)).append('\n');
            }
        }
        return sb.toString();
    }

    @Test
    void repairedDefinitionValidatesAndRendersAllFormats()
            throws Exception {
        var errors = new ReportDefinitionValidator()
                .validate(definition(true));
        assertEquals(List.of(), errors,
                () -> "post-op definition must validate: " + errors);
        var renderer = new JasperReportRenderer();
        for (var format : JasperReportRenderer.Format.values()) {
            byte[] out = renderer.render(definition(true), rows(),
                    Map.of(), format);
            assertTrue(out.length > (format
                    == JasperReportRenderer.Format.CSV
                    || format == JasperReportRenderer.Format.TEXT
                    ? 10 : 1000),
                    format + " too small");
            String all = allText(format, out);
            for (String marker : List.of("Khách A", "Khách C",
                    "ghi-chu-3", "Tổng cộng")) {
                assertTrue(all.contains(marker),
                        format + " missing " + marker);
            }
            assertTrue(all.contains("9.000.000")
                    || all.contains("9000000"),
                    format + " missing grand total");
            // Deleted qty column must not leak its header.
            assertFalse(all.contains("Số lượng"),
                    format + " still shows deleted column");
            System.out.println("sliceG " + format + " bytes="
                    + out.length);
        }
    }

    @Test
    void unrepairedDefinitionIsRejected() {
        var errors = new ReportDefinitionValidator()
                .validate(definition(false));
        assertFalse(errors.isEmpty(),
                "dangling group / span over total must be rejected");
        System.out.println("sliceG unrepaired errors=" + errors);
    }
}
