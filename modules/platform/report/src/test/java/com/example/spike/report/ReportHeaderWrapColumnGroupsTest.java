package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.example.spike.report.domain.ReportColumnLayout;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportTableLayout;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * headerWrapMode tách khỏi detail wrapMode + columnGroups
 * align/headerWrapMode (2026-12-26): header ELLIPSIS/CLIP một
 * dòng dù detail WRAP, header WRAP cao lên dù detail CLIP, mọi
 * header cell cùng một height, export PDF/XLSX/DOCX parse-back.
 */
class ReportHeaderWrapColumnGroupsTest {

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

    private static Map<String, Object> tableEl() {
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "soLieu");
        group.put("label", "Số liệu bán hàng trong kỳ báo cáo");
        group.put("children", List.of("qty", "amount"));
        group.put("align", "LEFT");
        group.put("headerWrapMode", "CLIP");
        Map<String, Object> table = new LinkedHashMap<>();
        // Header-wrap/column-group geometry oracle is the
        // flatten lowering; absent defaults to NATIVE now.
        table.put("engine", "FLATTEN");
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("columnGroups", List.of(group));
        table.put("columns", List.of(
                col("itemName",
                        "Tên hàng hoá chi tiết theo chứng từ gốc",
                        50, Map.of("wrapMode", "WRAP",
                                "headerWrapMode", "ELLIPSIS")),
                col("qty", "Số lượng hàng hoá xuất bán", 25,
                        Map.of("align", "RIGHT", "format", "#,##0.##",
                                "wrapMode", "WRAP",
                                "headerWrapMode", "WRAP")),
                col("amount", "Thành tiền sau chiết khấu thương mại",
                        40, Map.of("align", "RIGHT",
                                "format", "#,##0",
                                "headerWrapMode", "SCALE_FONT")),
                col("note", "Ghi chú", 71,
                        Map.of("wrapMode", "CLIP",
                                "headerWrapMode", "WRAP"))));
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", "lines");
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(186));
        element.put("height", mm(6));
        element.put("table", table);
        return element;
    }

    private static Map<String, Object> def() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "header-wrap-colgroups");
        def.put("name", "header-wrap-colgroups");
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
                Map.of("key", "itemName", "label", "Tên hàng",
                        "type", "STRING"),
                Map.of("key", "qty", "label", "Số lượng",
                        "type", "NUMBER"),
                Map.of("key", "amount", "label", "Thành tiền",
                        "type", "MONEY"),
                Map.of("key", "note", "label", "Ghi chú",
                        "type", "STRING")));
        def.put("dataset", dataset);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", "detail");
        detail.put("type", "DETAIL");
        detail.put("height", mm(6));
        detail.put("elements", List.of(tableEl()));
        def.put("bands", List.of(detail));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("itemName",
                        "Bút bi Thiên Long loại tốt viết êm tay "
                                + "không lem mực trên giấy mỏng",
                        "qty", new BigDecimal(10),
                        "amount", new BigDecimal(50000),
                        "note", "hộp 20 cây"),
                Map.of("itemName", "Giấy A4 Double A",
                        "qty", new BigDecimal(5),
                        "amount", new BigDecimal(325000),
                        "note", "giao nhiều dòng ghi chú dài"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableOf(
            Map<String, Object> def) {
        Map<String, Object> band = (Map<String, Object>)
                ((List<?>) def.get("bands")).get(0);
        Map<String, Object> element = (Map<String, Object>)
                ((List<?>) band.get("elements")).get(0);
        return (Map<String, Object>) element.get("table");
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

    @Test
    void validatorAcceptsAndRejectsHeaderWrapContract() {
        assertEquals(List.of(), validator.validate(def()).stream()
                .map(e -> e.code()).toList(),
                () -> validator.validate(def()).toString());

        Map<String, Object> badColumn = def();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> columns = (List<Map<String, Object>>)
                tableOf(badColumn).get("columns");
        columns.get(0).put("headerWrapMode", "WRAP_TAT_CA");
        assertTrue(validator.validate(badColumn).stream()
                .anyMatch(e -> e.code()
                        .equals("REPORT_TABLE_PROPS")));

        Map<String, Object> badGroup = def();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>)
                tableOf(badGroup).get("columnGroups");
        groups.get(0).put("align", "GIUA");
        assertTrue(validator.validate(badGroup).stream()
                .anyMatch(e -> e.code()
                        .equals("REPORT_TABLE_PROPS")));

        Map<String, Object> badGroupWrap = def();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups2 =
                (List<Map<String, Object>>)
                        tableOf(badGroupWrap).get("columnGroups");
        groups2.get(0).put("headerWrapMode", "TU_DO");
        assertTrue(validator.validate(badGroupWrap).stream()
                .anyMatch(e -> e.code()
                        .equals("REPORT_TABLE_PROPS")));
    }

    @Test
    void solverHeaderGeometryIndependentOfDetailWrap() {
        Map<String, Object> element = new LinkedHashMap<>(tableEl());
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(
                element, List.of(), 273, 0.01);
        assertTrue(parsed.result().ok(),
                () -> parsed.result().diagnostics().toString());
        // ELLIPSIS header: one line although detail wraps.
        assertEquals(1, parsed.result().leaf("itemName")
                .headerLines());
        assertEquals(false, parsed.result().leaf("itemName")
                .headerWrap());
        // WRAP header over a narrow column: grows.
        assertTrue(parsed.result().leaf("qty").headerLines() >= 2,
                "qty header must wrap: "
                        + parsed.result().leaf("qty"));
        // SCALE_FONT header: one line.
        assertEquals(1, parsed.result().leaf("amount")
                .headerLines());
        ReportColumnLayout.Span span = parsed.result().spans()
                .stream().filter(s -> s.key().equals("soLieu"))
                .findFirst().orElseThrow();
        assertEquals("LEFT", span.align());
        assertEquals("CLIP", span.headerWrapMode());
        assertEquals(1, span.headerLines());
        assertEquals(parsed.result().leaf("qty").xMm(), span.xMm(),
                0.01);
    }

    @Test
    void legacyColumnInheritsDetailWrapForHeader() {
        Map<String, Object> column = col("qty",
                "Số lượng hàng hoá xuất bán", 25,
                Map.of("wrapMode", "CLIP"));
        assertEquals("CLIP", ReportTableLayout.headerWrapMode(column));
        column.remove("wrapMode");
        column.put("allowWrap", false);
        assertEquals("CLIP", ReportTableLayout.headerWrapMode(column));
        column.remove("allowWrap");
        assertEquals("WRAP", ReportTableLayout.headerWrapMode(column));
    }

    @Test
    void fillHeaderCellsShareOneHeightAndEllipsisPrints()
            throws Exception {
        JasperPrint print = renderer.fill(def(), rows(), Map.of());
        List<JRPrintText> headers = new ArrayList<>();
        List<JRPrintText> spans = new ArrayList<>();
        for (var page : print.getPages()) {
            List<JRPrintText> texts = new ArrayList<>();
            collectTexts(page.getElements(), texts);
            for (JRPrintText text : texts) {
                if (text.getKey() != null
                        && text.getKey().startsWith("thead:")) {
                    if (text.getKey().startsWith("thead:__span")) {
                        spans.add(text);
                    } else {
                        headers.add(text);
                    }
                }
            }
        }
        assertEquals(4, headers.size(), headers.toString());
        // Header rectangle tiles (slice C): uncovered leaves
        // (itemName, note) span group row + leaf row, covered
        // leaves (qty, amount) share the leaf row under the span.
        // Every cell shares the header bottom; no hole above an
        // uncovered leaf.
        int top = headers.stream().mapToInt(JRPrintText::getY)
                .min().orElse(0);
        int bottom = headers.stream()
                .mapToInt(h -> h.getY() + h.getHeight()).max()
                .orElse(0);
        for (JRPrintText header : headers) {
            assertEquals(bottom, header.getY() + header.getHeight(),
                    "shared header bottom: " + header.getKey());
        }
        var byKey = new java.util.HashMap<String, JRPrintText>();
        headers.forEach(h -> byKey.put(h.getKey(), h));
        assertEquals(top, byKey.get("thead:itemName").getY(),
                "uncovered itemName spans group row");
        assertEquals(top, byKey.get("thead:note").getY(),
                "uncovered note spans group row");
        assertEquals(byKey.get("thead:qty").getY(),
                byKey.get("thead:amount").getY(),
                "covered leaves share leaf row top");
        assertEquals(byKey.get("thead:qty").getHeight(),
                byKey.get("thead:amount").getHeight(),
                "covered leaves share leaf row height");
        assertTrue(byKey.get("thead:qty").getHeight() > 14,
                "wrapped qty header grows the row: "
                        + byKey.get("thead:qty").getHeight());
        String all = headers.stream()
                .map(t -> String.valueOf(t.getFullText()))
                .reduce("", (a, b) -> a + "|" + b);
        assertTrue(all.contains("…"),
                "ELLIPSIS header prints marker: " + all);
        assertTrue(all.replace("\n", " ").contains("Số lượng"),
                all);
        assertEquals(1, spans.size());
        assertTrue(String.valueOf(spans.get(0).getFullText())
                .contains("Số liệu"), spans.get(0).getFullText());
        // Group row sits directly above the covered leaf row and
        // level with the top of the uncovered leaves.
        assertEquals(byKey.get("thead:qty").getY(),
                spans.get(0).getY() + spans.get(0).getHeight());
        assertEquals(top, spans.get(0).getY());
    }

    @Test
    void exportPdfXlsxDocxCarryGroupAndEllipsis() throws Exception {
        for (JasperReportRenderer.Format format : List.of(
                JasperReportRenderer.Format.PDF,
                JasperReportRenderer.Format.XLSX,
                JasperReportRenderer.Format.DOCX)) {
            byte[] bytes = renderer.render(def(), rows(), Map.of(),
                    format);
            evidence("header-colgroups." + format.name()
                    .toLowerCase(java.util.Locale.ROOT), bytes);
            String text = format == JasperReportRenderer.Format.PDF
                    ? pdfText(bytes)
                    : String.join(" ", zipXml(bytes).values());
            assertTrue(text.contains("Số liệu"),
                    format + " group label: " + text.length());
            assertTrue(text.contains("…"),
                    format + " ellipsis marker");
            assertTrue(text.contains("Bút bi"),
                    format + " detail row");
            assertTrue(text.contains("325.000")
                    || text.contains("325000"), format + " amount");
        }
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
}
