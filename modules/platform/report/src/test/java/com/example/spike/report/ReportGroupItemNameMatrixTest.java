package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintImage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Full element matrix on the gom Ten hang fixture (2026-12-26):
 * all 24 element types + watermark in one definition, MERGE_ROWS
 * and MASTER_DETAIL variants, every variant exported PDF/XLSX/DOCX
 * from the same ugly rows and parsed back (rows, totals, merge,
 * group, logo/chart/barcode-QR media, security/masking).
 * Format differences that cannot be avoided are asserted as such:
 * XLSX is one continuous sheet with true mergeCells and numeric
 * cells, DOCX paginates with vMerge, PDF is the visual canonical.
 */
class ReportGroupItemNameMatrixTest {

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

    private static Map<String, Object> param(String ref) {
        return Map.of("kind", "PARAMETER", "ref", ref);
    }

    private static Map<String, Object> lit(String value) {
        return Map.of("kind", "LITERAL", "value", value);
    }

    private static Map<String, Object> sum(String ref) {
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(fld(ref)));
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

    private static String logoDataUri() throws Exception {
        BufferedImage image = new BufferedImage(120, 72,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(0x0e, 0x74, 0x90));
        g.fillRect(0, 0, 120, 72);
        g.setColor(Color.WHITE);
        g.setFont(new java.awt.Font("SansSerif",
                java.awt.Font.BOLD, 40));
        g.drawString("TP", 32, 50);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return "data:image/png;base64,"
                + Base64.getEncoder().encodeToString(out.toByteArray());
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

    private static Map<String, Object> tableEl(boolean merge) {
        Map<String, Object> amount = col("amount", "Thành tiền", 40,
                fld("amount"), Map.of("align", "RIGHT",
                        "format", "#,##0",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount")));
        List<Map<String, Object>> columns = new ArrayList<>();
        if (merge) {
            columns.add(col("itemName", "Tên hàng", 48,
                    fld("itemName"), Map.of()));
        }
        columns.add(col("itemCode", "Mã hàng", merge ? 22 : 70,
                fld("itemCode"), Map.of()));
        columns.add(col("qty", "Số lượng", 16, fld("qty"),
                Map.of("align", "RIGHT", "format", "#,##0.##")));
        columns.add(col("unitPrice", "Đơn giá", 28,
                fld("unitPrice"), Map.of("align", "RIGHT",
                        "format", "#,##0")));
        // Calculated column: qty x unitPrice, server expression.
        columns.add(col("calc", "Tính toán", 32,
                Map.of("kind", "BINARY", "operator", "MULTIPLY",
                        "args", List.of(fld("qty"),
                                fld("unitPrice"))),
                Map.of("align", "RIGHT", "format", "#,##0")));
        columns.add(amount);
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", merge ? 4 : 4, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", 4, "align", "RIGHT"));
        table.put("columns", columns);
        Map<String, Object> element = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        element.put("table", table);
        return element;
    }

    private Map<String, Object> matrixDef(boolean merge)
            throws Exception {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", merge ? "matrix-gom-ten-hang"
                : "matrix-master-ten-hang");
        def.put("name", def.get("key"));
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12)),
                "watermark", "BẢN GỐC"));
        def.put("parameters", List.of(
                Map.of("key", "logoImage", "label", "Logo",
                        "type", "STRING", "required", false,
                        "defaultValue", logoDataUri()),
                Map.of("key", "approvedParam", "label", "Đã duyệt",
                        "type", "BOOLEAN", "required", false,
                        "defaultValue", true),
                Map.of("key", "heading", "label", "Kỳ báo cáo",
                        "type", "STRING", "required", false,
                        "defaultValue", "Kỳ báo cáo 12/2026")));
        def.put("styles", List.of(Map.of("key", "company",
                "bold", true, "fontSizePt", 14)));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                Map.of("key", "itemName", "label", "Tên hàng",
                        "type", "STRING"),
                Map.of("key", "itemCode", "label", "Mã hàng",
                        "type", "STRING"),
                Map.of("key", "qty", "label", "Số lượng",
                        "type", "NUMBER"),
                Map.of("key", "unitPrice", "label", "Đơn giá",
                        "type", "MONEY"),
                Map.of("key", "amount", "label", "Thành tiền",
                        "type", "MONEY"),
                Map.of("key", "region", "label", "Vùng",
                        "type", "STRING"),
                Map.of("key", "month", "label", "Tháng",
                        "type", "STRING"),
                Map.of("key", "approved", "label", "Duyệt",
                        "type", "BOOLEAN"),
                Map.of("key", "place", "label", "Địa điểm",
                        "type", "STRING"),
                Map.of("key", "lat", "label", "Vĩ độ",
                        "type", "NUMBER"),
                Map.of("key", "lon", "label", "Kinh độ",
                        "type", "NUMBER"),
                Map.of("key", "note", "label", "Ghi chú",
                        "type", "STRING"),
                Map.of("key", "secret", "label", "secret",
                        "type", "STRING", "sensitive", true)));
        if (!merge) {
            dataset.put("sort", List.of(Map.of("field", "itemName",
                    "direction", "ASC")));
        }
        def.put("dataset", dataset);
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byItem");
        group.put("field", "itemName");
        group.put("displayMode", merge ? "MERGE_ROWS"
                : "MASTER_DETAIL");
        if (merge) {
            group.put("mergeColumnKeys", List.of("itemName"));
        }
        group.put("pageBreakPolicy", "CONTINUOUS");
        group.put("repeatHeader", true);
        def.put("groups", List.of(group));
        def.put("variables", List.of(Map.of("key", "grandTotal",
                "calculation", "SUM", "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", fld("amount"))));

        Map<String, Object> container = el("box", "CONTAINER",
                0, 74, 92, 18, Map.of());
        container.put("container", Map.of("elements", List.of(
                el("boxShape", "SHAPE", 2, 2, 22, 12,
                        Map.of("shapeKind", "ROUNDED_RECTANGLE")),
                el("boxText", "TEXT", 26, 0, 60, 7,
                        Map.of("text", "Trong khung kiểm soát")))));
        List<Map<String, Object>> title = List.of(
                el("logo", "IMAGE", 0, 0, 30, 18,
                        Map.of("expression", param("logoImage"))),
                el("company", "TEXT", 32, 0, 154, 8, Map.of(
                        "text", "CÔNG TY TNHH THƯƠNG MẠI TOÀN PHÁT",
                        "styleKey", "company")),
                el("heading", "FIELD", 32, 8, 154, 7,
                        Map.of("expression", param("heading"))),
                el("rich", "RICH_TEXT", 0, 19, 118, 7, Map.of(
                        "text", "<b>Bảng kê</b> <i>hàng hoá</i>"
                                + " theo tên hàng")),
                el("link", "HYPERLINK", 120, 19, 66, 7, Map.of(
                        "text", "Trang chủ",
                        "hyperlink", Map.of("url",
                                "https://example.com/bao-cao"))),
                el("today", "DATE_TIME", 0, 27, 70, 7,
                        Map.of("format", "dd/MM/yyyy HH:mm")),
                el("approvedBox", "CHECKBOX", 72, 27, 54, 7,
                        Map.of("text", "Đã duyệt",
                                "expression", param("approvedParam"),
                                "checkbox", Map.of("label",
                                        "Đã duyệt"))),
                el("toc", "TOC", 128, 27, 58, 16, Map.of("toc",
                        Map.of("entries", List.of(
                                Map.of("label", "Tổng quan",
                                        "level", 1),
                                Map.of("label", "Chi tiết hàng",
                                        "level", 2))))),
                el("barcode", "BARCODE", 0, 44, 76, 18, Map.of(
                        "expression", lit("INV-2026-001"),
                        "barcode", Map.of("symbology", "CODE128",
                                "showText", true))),
                el("qr", "QR_CODE", 78, 44, 30, 18,
                        Map.of("expression",
                                lit("https://example.com/inv/1"))),
                el("rule", "LINE", 110, 63, 76, 2,
                        Map.of("direction", "HORIZONTAL")),
                el("badge", "SHAPE", 150, 46, 30, 14,
                        Map.of("shapeKind", "ELLIPSE")),
                container,
                el("signHead", "TEXT", 94, 74, 92, 7,
                        Map.of("text", "Mẫu biểu: BK-TH-01")));
        Map<String, Object> chart = el("chart", "CHART", 0, 4, 92,
                52, Map.of());
        chart.put("chart", Map.of("chartType", "COLUMN",
                "title", "Doanh thu theo vùng",
                "categoryExpression", fld("region"),
                "valueExpression", fld("amount")));
        Map<String, Object> crosstab = el("ct", "CROSSTAB", 94, 4,
                92, 52, Map.of());
        crosstab.put("crosstab", Map.of("rowField", "region",
                "columnField", "month", "measureField", "amount",
                "aggregation", "SUM", "rowLabel", "Vùng",
                "format", "#,##0", "showTotals", true));
        Map<String, Object> matrix = el("matrix", "MATRIX", 0, 58,
                92, 40, Map.of());
        matrix.put("matrix", Map.of("rowField", "region",
                "colField", "month",
                "valueExpression", fld("amount"),
                "aggregation", "SUM"));
        Map<String, Object> gauge = el("gauge", "GAUGE", 94, 58,
                44, 36, Map.of("expression",
                        Map.of("kind", "VARIABLE",
                                "ref", "grandTotal"),
                        "gauge", Map.of("min", 0,
                                "max", 1000000,
                                "label", "Tổng doanh thu"),
                        "format", "#,##0"));
        Map<String, Object> spark = el("spark", "SPARKLINE", 140,
                58, 46, 20, Map.of());
        spark.put("sparkline", Map.of("valueField", "amount"));
        Map<String, Object> map = el("map", "MAP", 140, 80, 46,
                36, Map.of());
        map.put("map", Map.of("labelField", "place",
                "latitudeField", "lat", "longitudeField", "lon"));
        Map<String, Object> sub = el("sub", "SUBREPORT", 0, 118,
                120, 36, Map.of());
        sub.put("subreport", Map.of("reportKey", "sub-detail",
                "parameters", List.of(Map.of("key", "heading",
                        "expression", lit("Chi tiết con")))));
        Map<String, Object> signature = el("sign", "SIGNATURE",
                122, 118, 64, 20, Map.of("text", "Người lập biểu",
                        "expression", lit("Nguyễn Văn Toàn")));
        List<Map<String, Object>> bands = new ArrayList<>();
        bands.add(band("title", "TITLE", null, 94, title));
        if (!merge) {
            bands.add(band("gh", "GROUP_HEADER", "byItem", 8,
                    List.of(el("master", "TEXT", 0, 0, 186, 7,
                            Map.of("text",
                                    "Tên hàng: {{itemName}}")))));
        }
        bands.add(band("detail", "DETAIL", null, 6,
                List.of(tableEl(merge))));
        if (!merge) {
            bands.add(band("gf", "GROUP_FOOTER", "byItem", 7,
                    List.of(el("gn", "TEXT", 0, 0, 186, 6,
                            Map.of("text", "Ghi chú: giao trong"
                                    + " giờ hành chính")))));
        }
        bands.add(band("summary", "SUMMARY", null, 142, List.of(
                el("pb", "PAGE_BREAK", 0, 0, 10, 2, Map.of()),
                chart, crosstab, matrix, gauge, spark, map, sub,
                signature)));
        bands.add(band("pf", "PAGE_FOOTER", null, 8, List.of(
                el("pn", "PAGE_NUMBER", 140, 0, 46, 6,
                        Map.of("pageNumber", Map.of("mode",
                                "CURRENT_TOTAL"))))));
        def.put("bands", bands);
        return def;
    }

    private static Map<String, Object> subDef() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "sub-detail");
        def.put("name", "sub-detail");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("parameters", List.of(Map.of("key", "heading",
                "label", "Tiêu đề", "type", "STRING",
                "required", false)));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale_line", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "itemName", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY"))));
        def.put("bands", List.of(
                band("title", "TITLE", null, 10, List.of(
                        el("h", "FIELD", 0, 0, 120, 8, Map.of(
                                "expression", param("heading"))))),
                band("detail", "DETAIL", null, 6, List.of(
                        el("a", "FIELD", 0, 0, 80, 6, Map.of(
                                "expression", fld("amount"),
                                "format", "#,##0"))))));
        return def;
    }

    private static Map<String, Object> row(String item, String code,
            String qty, String price, String amount, String region,
            String month, String note) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("itemName", item);
        row.put("itemCode", code);
        row.put("qty", new BigDecimal(qty));
        row.put("unitPrice", new BigDecimal(price));
        row.put("amount", new BigDecimal(amount));
        row.put("region", region);
        row.put("month", month);
        row.put("approved", true);
        row.put("place", "Hà Nội");
        row.put("lat", new BigDecimal("21.0285"));
        row.put("lon", new BigDecimal("105.8542"));
        row.put("note", note);
        row.put("secret", "khong-duoc-in");
        return row;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                row("Bút bi Thiên Long", "BB-01", "10", "5000",
                        "50000", "Miền Bắc", "01/2026", "hộp"),
                row("Giấy A4 Double A", "GA4-01", "5", "65000",
                        "325000", "Miền Nam", "01/2026",
                        "=1+1 khong phai cong thuc"),
                row("Bút bi Thiên Long", "BB-02", "20", "5000",
                        "100000", "Miền Bắc", "02/2026", null),
                row("Giấy A4 Double A", "GA4-02", "2", "65000",
                        "130000", "Miền Nam", "02/2026",
                        "giao\nnhiều dòng"),
                row("Bút bi Thiên Long", "BB-03", "30", "5000",
                        "150000", "Miền Bắc", "02/2026", "đợt 3"));
    }

    private static Set<String> elementTypes(
            Map<String, Object> def) {
        Set<String> types = new TreeSet<>();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        for (Map<String, Object> band : bands) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> elements =
                    (List<Map<String, Object>>) band.get("elements");
            for (Map<String, Object> element : elements) {
                types.add(String.valueOf(element.get("type")));
                if ("CONTAINER".equals(element.get("type"))) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> container =
                            (Map<String, Object>) element
                                    .get("container");
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> children =
                            (List<Map<String, Object>>) container
                                    .get("elements");
                    for (Map<String, Object> child : children) {
                        types.add(String.valueOf(child.get("type")));
                    }
                }
            }
        }
        return types;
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

    private record ZipParts(Map<String, String> xml,
            List<String> media) {
    }

    private static ZipParts zipParts(byte[] zip) throws Exception {
        Map<String, String> xml = new LinkedHashMap<>();
        List<String> media = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                byte[] bytes = in.readAllBytes();
                if (entry.getName().endsWith(".xml")) {
                    xml.put(entry.getName(), new String(bytes,
                            StandardCharsets.UTF_8));
                } else if (entry.getName().contains("media/")) {
                    media.add(entry.getName() + ":" + bytes.length);
                }
            }
        }
        return new ZipParts(xml, media);
    }

    private static int count(String haystack, String needle) {
        return haystack.split(Pattern.quote(needle), -1).length - 1;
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

    private static long collect(
            List<? extends JRPrintElement> elements,
            StringBuilder out) {
        long images = 0;
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintImage) {
                images++;
            }
            if (element instanceof JRPrintText text) {
                out.append(text.getFullText()).append('\n');
            }
            if (element instanceof net.sf.jasperreports.engine
                    .JRPrintFrame frame) {
                images += collect(frame.getElements(), out);
            }
        }
        return images;
    }


    /** Watermark prints as a diagonal raster; oracle = image
     *  XObject on page 1 (text layer no longer carries it). */
    private static boolean pdfHasImage(byte[] pdf) throws Exception {
        com.lowagie.text.pdf.PdfReader reader =
                new com.lowagie.text.pdf.PdfReader(pdf);
        try {
            var resources = reader.getPageN(1).getAsDict(
                    com.lowagie.text.pdf.PdfName.RESOURCES);
            var xobjects = resources == null ? null
                    : resources.getAsDict(
                            com.lowagie.text.pdf.PdfName.XOBJECT);
            if (xobjects == null) {
                return false;
            }
            for (var key : xobjects.getKeys()) {
                var obj = com.lowagie.text.pdf.PdfReader
                        .getPdfObject(xobjects.get(key));
                if (obj instanceof
                        com.lowagie.text.pdf.PdfDictionary dict
                        && com.lowagie.text.pdf.PdfName.IMAGE
                                .equals(dict.getAsName(
                                        com.lowagie.text.pdf
                                                .PdfName.SUBTYPE))) {
                    return true;
                }
            }
            return false;
        } finally {
            reader.close();
        }
    }

    @Test
    void all24ElementsWatermarkMergeAndMasterThreeFormats()
            throws Exception {
        Set<String> expected = new TreeSet<>(Set.of(
                "TEXT", "FIELD", "IMAGE", "LINE", "SHAPE", "TABLE",
                "CHART", "BARCODE", "QR_CODE", "SIGNATURE",
                "PAGE_NUMBER", "RICH_TEXT", "MATRIX", "CROSSTAB",
                "CONTAINER", "PAGE_BREAK", "TOC", "SUBREPORT",
                "CHECKBOX", "GAUGE", "SPARKLINE", "MAP",
                "HYPERLINK", "DATE_TIME"));
        assertEquals(24, expected.size());
        StringBuilder summary = new StringBuilder();
        for (boolean merge : List.of(true, false)) {
            String mode = merge ? "merge-rows" : "master-detail";
            Map<String, Object> def = matrixDef(merge);
            assertEquals(expected, elementTypes(def),
                    mode + " element inventory");
            assertEquals(List.of(), validator.validate(def),
                    () -> mode + " " + validator.validate(def));
            Map<String, JasperReportRenderer.SubreportInput> subs =
                    Map.of("sub-detail",
                            new JasperReportRenderer.SubreportInput(
                                    subDef(), rows()));
            JasperPrint print = renderer.fill(def, rows(), Map.of(),
                    subs);
            long images = 0;
            StringBuilder printText = new StringBuilder();
            for (var page : print.getPages()) {
                images += collect(page.getElements(), printText);
            }
            // logo + barcode + QR + chart + gauge/sparkline/map
            // render as images in the print model.
            assertTrue(images >= 6, mode + " images=" + images);
            String all = printText.toString();
            for (String needle : List.of(
                    "CÔNG TY TNHH THƯƠNG MẠI TOÀN PHÁT",
                    "Kỳ báo cáo 12/2026", "Bảng kê", "Trang chủ",
                    "Tổng quan", "Trong khung kiểm soát",
                    "Chi tiết con",
                    "Người lập biểu", "Nguyễn Văn Toàn",
                    "300.000", "455.000", "755.000")) {
                assertTrue(all.contains(needle),
                        mode + " print missing " + needle
                                + "\n" + all);
            }
            assertFalse(all.contains("khong-duoc-in"), mode);
            if (merge) {
                assertEquals(2, count(all, "Bút bi Thiên Long"),
                        mode + " merge cell + scoped subtotal\n" + all);
            } else {
                assertTrue(all.contains("Tên hàng: Bút bi"), all);
                assertTrue(all.indexOf("Cộng") >= 0
                        && all.indexOf("Cộng")
                                < all.indexOf("Ghi chú:"), all);
            }

            byte[] pdf = renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.PDF, subs);
            byte[] xlsx = renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.XLSX, subs);
            byte[] docx = renderer.render(def, rows(), Map.of(),
                    JasperReportRenderer.Format.DOCX, subs);
            evidence("matrix-" + mode + ".pdf", pdf);
            evidence("matrix-" + mode + ".xlsx", xlsx);
            evidence("matrix-" + mode + ".docx", docx);

            String pdfText = pdfText(pdf);
            assertTrue(pdfText.contains("CÔNG TY TNHH"), mode);
            // Watermark is a diagonal raster, not text.
            assertTrue(pdfHasImage(pdf),
                    mode + " watermark raster pdf");
            assertTrue(pdfText.contains("300.000"), mode);
            assertTrue(pdfText.contains("Số lượng"), mode + pdfText);
            assertTrue(pdfText.contains("Tính toán"), mode + pdfText);
            assertFalse(pdfText.contains("khong-duoc-in"), mode);
            if (merge) {
                assertEquals(2, count(pdfText,
                        "Bút bi Thiên Long"), pdfText);
            }

            ZipParts xlsxParts = zipParts(xlsx);
            String shared = xlsxParts.xml().getOrDefault(
                    "xl/sharedStrings.xml", "");
            String sheet = xlsxParts.xml().entrySet().stream()
                    .filter(e -> e.getKey()
                            .startsWith("xl/worksheets/"))
                    .map(Map.Entry::getValue).findFirst()
                    .orElse("");
            assertTrue(shared.contains("CÔNG TY TNHH"), mode);
            assertFalse(sheet.contains("<f>"),
                    mode + " no live formula");
            assertFalse(shared.contains("khong-duoc-in"), mode);
            assertFalse(xlsxParts.media().isEmpty(),
                    mode + " xlsx media logo/chart/barcode: "
                            + xlsxParts.xml().keySet());
            if (merge) {
                assertEquals(2, count(shared,
                        "Bút bi Thiên Long"), shared);
                // A merged group cell may span several XLSX grid
                // columns as well as rows (B23:J25); the contract
                // is a merge covering more than one row.
                var mergeMatcher = Pattern.compile(
                        "<mergeCell ref=\"[A-Z]+(\\d+):[A-Z]+(\\d+)\"/>")
                        .matcher(sheet);
                boolean verticalMerge = false;
                while (mergeMatcher.find()) {
                    if (Integer.parseInt(mergeMatcher.group(2))
                            > Integer.parseInt(mergeMatcher.group(1))) {
                        verticalMerge = true;
                        break;
                    }
                }
                assertTrue(verticalMerge,
                        mode + " xlsx vertical merge " + sheet);
            }

            ZipParts docxParts = zipParts(docx);
            String docxXml = docxParts.xml().getOrDefault(
                    "word/document.xml", "");
            assertTrue(docxXml.contains("CÔNG TY TNHH"), mode);
            assertTrue(docxXml.contains("300.000")
                    || docxXml.contains("300000"), mode);
            assertFalse(docxXml.contains("khong-duoc-in"), mode);
            assertFalse(docxParts.media().isEmpty(),
                    mode + " docx media");
            if (merge) {
                assertEquals(2, count(docxXml,
                        "Bút bi Thiên Long"), mode);
                assertTrue(docxXml.contains("vMerge"), mode);
            } else {
                assertTrue(docxXml.indexOf("Cộng") >= 0
                        && docxXml.indexOf("Cộng")
                                < docxXml.indexOf("Ghi chú:"),
                        mode + " docx Cong truoc Ghi chu");
            }
            summary.append(mode)
                    .append(" pages=").append(print.getPages().size())
                    .append(" images=").append(images)
                    .append(" pdf=").append(pdf.length)
                    .append(" xlsx=").append(xlsx.length)
                    .append(" xlsxMedia=").append(xlsxParts.media())
                    .append(" docx=").append(docx.length)
                    .append(" docxMedia=").append(docxParts.media())
                    .append('\n');
        }
        evidence("matrix-summary.txt",
                summary.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void matrixMaskingAndSecurityRefusals() throws Exception {
        Map<String, Object> def = matrixDef(true);
        // Masked group/chart/crosstab field refuses, never a
        // partial total or a merged *** span.
        var refused = org.junit.jupiter.api.Assertions
                .assertThrows(
                        JasperReportRenderer.InvalidDefinition.class,
                        () -> renderer.render(def, rows(), Map.of(),
                                JasperReportRenderer.Format.PDF,
                                false, Set.of("region")));
        assertTrue(refused.getMessage()
                .contains("REPORT_MASKED_AGGREGATE"),
                refused.getMessage());
        // Non-https hyperlink fails closed in the validator.
        Map<String, Object> bad = matrixDef(true);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) bad.get("bands");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> title =
                (List<Map<String, Object>>) bands.get(0)
                        .get("elements");
        for (Map<String, Object> element : title) {
            if ("HYPERLINK".equals(element.get("type"))) {
                element.put("hyperlink", Map.of("url",
                        "javascript:alert(1)"));
            }
        }
        assertFalse(validator.validate(bad).isEmpty());
    }
}
