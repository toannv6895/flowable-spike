package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/** Team B slice B4 probe: exact row counts, group DESC, chart colours. */
class ReportTeamB4ProbeTest {
    private final JasperReportRenderer renderer = new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    @Test
    void multiTableOwnDatasetRowsExactlyOnce() throws Exception {
        Map<String, Object> def = baseDef("b4-multi");
        Map<String, Object> t1 = tableEl("bang1", List.of(
                col("itemName", "Ten", 90, Map.of()),
                col("amount", "Tien", 50, moneyFooter())), "TONGMOT");
        Map<String, Object> t2 = tableEl("bang2", List.of(
                col("dept", "Phong", 90, Map.of()),
                col("cost", "Chi", 50, Map.of("align", "RIGHT",
                        "format", "#,##0",
                        "footerExpression", sum("cost")))), "TONGHAI");
        spec(t2).put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "dept_cost", "maxRows", 1000,
                "fields", List.of(field("dept", "STRING"),
                        field("cost", "MONEY"))));
        t2.put("y", mm(8));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 16, List.of(t1, t2))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        List<Map<String, Object>> rows = List.of(
                row("ALPHAONE", "100000"), row("BETATWO", "200000"),
                row("GAMMATHREE", "300000"));
        Map<String, JasperReportRenderer.TableInput> tables = Map.of(
                "bang2", new JasperReportRenderer.TableInput(List.of(
                        Map.of("dept", "DEPTXONE", "cost", bd("11000")),
                        Map.of("dept", "DEPTYTWO", "cost", bd("22000"))),
                        Set.of()));
        String text = printText(renderer.fill(def, rows, Map.of(),
                Set.of(), tables));
        System.out.println("B4 multi own text=" + text);
        for (String marker : List.of("ALPHAONE", "BETATWO",
                "GAMMATHREE", "DEPTXONE", "DEPTYTWO",
                "TONGMOT", "TONGHAI")) {
            assertEquals(1, count(text, marker), marker + " in " + text);
        }
    }

    @Test
    void multiTableSharedRootRowsOncePerTable() throws Exception {
        Map<String, Object> def = baseDef("b4-shared");
        Map<String, Object> t1 = tableEl("bang1", List.of(
                col("itemName", "Ten", 90, Map.of()),
                col("amount", "Tien", 50, moneyFooter())), "TONGMOT");
        Map<String, Object> t2 = tableEl("bang2", List.of(
                col("itemName", "Ten2", 90, Map.of()),
                col("amount", "Tien2", 50, moneyFooter())), "TONGHAI");
        t2.put("y", mm(8));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 16, List.of(t1, t2))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        String text = printText(renderer.fill(def, List.of(
                row("ALPHAONE", "100000"), row("BETATWO", "200000"),
                row("GAMMATHREE", "300000")), Map.of(), Set.of(),
                Map.of()));
        System.out.println("B4 multi shared text=" + text);
        for (String marker : List.of("ALPHAONE", "BETATWO",
                "GAMMATHREE")) {
            assertEquals(2, count(text, marker), marker + " in " + text);
        }
        assertEquals(1, count(text, "TONGMOT"), text);
        assertEquals(1, count(text, "TONGHAI"), text);
    }

    @Test
    void groupSortDescendingDrivesRenderAllEngines() throws Exception {
        for (String engine : List.of("NATIVE", "FLATTEN",
                "DYNAMICJASPER")) {
            Map<String, Object> def = baseDef("b4-group-" + engine);
            @SuppressWarnings("unchecked")
            Map<String, Object> dataset = new LinkedHashMap<>(
                    (Map<String, Object>) def.get("dataset"));
            dataset.put("sort", List.of(Map.of("field", "itemName",
                    "direction", "DESC")));
            def.put("dataset", dataset);
            def.put("groups", List.of(Map.of("key", "byItem",
                    "field", "itemName",
                    "displayMode", "MASTER_DETAIL")));
            Map<String, Object> t = tableEl("bang", List.of(
                    col("itemName", "Ten", 90, Map.of()),
                    col("amount", "Tien", 50, Map.of("align", "RIGHT",
                            "format", "#,##0",
                            "footerExpression", sum("amount"),
                            "groupFooterExpression", sum("amount")))),
                    "TONG");
            spec(t).put("engine", engine);
            spec(t).put("groupFooterLabel", Map.of("text", "Cong",
                    "colSpan", 1, "align", "RIGHT"));
            def.put("bands", List.of(titleBand(),
                    band("detail", "DETAIL", null, 6, List.of(t))));
            var errors = validator.validate(def);
            System.out.println("B4 group " + engine + " errors=" + errors);
            assertTrue(errors.isEmpty(), engine + " " + errors);
            String text = printText(renderer.fill(def, List.of(
                    row("ALPHAONE", "100000"),
                    row("GAMMATHREE", "300000"),
                    row("BETATWO", "200000")), Map.of(), Set.of(),
                    Map.of()));
            System.out.println("B4 group " + engine + " text=" + text);
            int g = text.indexOf("GAMMATHREE");
            int b = text.indexOf("BETATWO");
            int a = text.indexOf("ALPHAONE");
            assertTrue(g >= 0 && g < b && b < a,
                    engine + " DESC order g=" + g + " b=" + b
                            + " a=" + a + " " + text);
        }
    }

    @Test
    void groupSortDescendingMergeRows() throws Exception {
        Map<String, Object> def = baseDef("b4-group-merge");
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("sort", List.of(Map.of("field", "itemName",
                "direction", "DESC")));
        def.put("dataset", dataset);
        def.put("groups", List.of(Map.of("key", "byItem",
                "field", "itemName", "displayMode", "MERGE_ROWS",
                "mergeColumnKeys", List.of("itemName"))));
        Map<String, Object> t = tableEl("bang", List.of(
                col("itemName", "Ten", 90, Map.of()),
                col("amount", "Tien", 50, Map.of("align", "RIGHT",
                        "format", "#,##0",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount")))),
                "TONG");
        spec(t).put("engine", "FLATTEN");
        spec(t).put("groupFooterLabel", Map.of("text", "Cong",
                "colSpan", 1, "align", "RIGHT"));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 6, List.of(t)),
                band("gf", "GROUP_FOOTER", "byItem", 8, List.of())));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        String text = printText(renderer.fill(def, List.of(
                row("ALPHAONE", "100000"), row("GAMMATHREE", "300000"),
                row("BETATWO", "200000")), Map.of(), Set.of(),
                Map.of()));
        System.out.println("B4 group MERGE text=" + text);
        assertTrue(text.indexOf("GAMMATHREE") < text.indexOf("BETATWO")
                && text.indexOf("BETATWO") < text.indexOf("ALPHAONE"),
                text);
    }


    @Test
    void multiTableOwnDatasetGroupSortDescending() throws Exception {
        Map<String, Object> def = baseDef("b4-multi-group-desc");
        Map<String, Object> t1 = tableEl("bang1", List.of(
                col("itemName", "Ten", 90, Map.of()),
                col("amount", "Tien", 50, moneyFooter())), "TONGMOT");
        Map<String, Object> t2 = tableEl("bang2", List.of(
                col("dept", "Phong", 90, Map.of()),
                col("cost", "Chi", 50, Map.of("align", "RIGHT",
                        "format", "#,##0",
                        "footerExpression", sum("cost"),
                        "groupFooterExpression", sum("cost")))),
                "TONGHAI");
        spec(t2).put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "dept_cost", "maxRows", 1000,
                "sort", List.of(Map.of("field", "dept",
                        "direction", "DESC")),
                "fields", List.of(field("dept", "STRING"),
                        field("cost", "MONEY"))));
        spec(t2).put("groups", List.of(Map.of("key", "byDept",
                "field", "dept", "displayMode", "MASTER_DETAIL")));
        spec(t2).put("groupFooterLabel", Map.of("text", "CongPhong",
                "colSpan", 1, "align", "RIGHT"));
        t2.put("y", mm(8));
        def.put("bands", List.of(titleBand(),
                band("detail", "DETAIL", null, 16, List.of(t1, t2))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        Map<String, JasperReportRenderer.TableInput> tables = Map.of(
                "bang2", new JasperReportRenderer.TableInput(List.of(
                        Map.of("dept", "DEPTAAA", "cost", bd("11000")),
                        Map.of("dept", "DEPTCCC", "cost", bd("33000")),
                        Map.of("dept", "DEPTBBB", "cost", bd("22000"))),
                        Set.of()));
        String text = printText(renderer.fill(def,
                List.of(row("ALPHAONE", "100000")), Map.of(),
                Set.of(), tables));
        System.out.println("B4 multi own group DESC text=" + text);
        assertTrue(text.indexOf("DEPTCCC") >= 0
                && text.indexOf("DEPTCCC") < text.indexOf("DEPTBBB")
                && text.indexOf("DEPTBBB") < text.indexOf("DEPTAAA"),
                text);
        for (String marker : List.of("DEPTAAA", "DEPTBBB",
                "DEPTCCC")) {
            assertEquals(1, count(text, marker), marker + " " + text);
        }
    }

    @Test
    void chartSeriesColorsReachPixels() throws Exception {
        // magenta + cyan are not in any default palette
        for (String type : List.of("COLUMN", "LINE", "AREA", "STACKED_BAR", "PIE",
                "SCATTER", "TIME_SERIES", "DOUGHNUT")) {
            Map<String, Object> def = chartDef(type);
            var errors = validator.validate(def);
            assertTrue(errors.isEmpty(), type + " " + errors);
            byte[] png = renderer.render(def, chartRows(), Map.of(),
                    JasperReportRenderer.Format.PNG);
            BufferedImage image = ImageIO.read(
                    new ByteArrayInputStream(png));
            long magenta = nearPixels(image, 255, 0, 255);
            long cyan = nearPixels(image, 0, 255, 255);
            System.out.println("B4 chart " + type + " magenta=" + magenta
                    + " cyan=" + cyan + " png=" + png.length
                    + " size=" + image.getWidth() + "x"
                    + image.getHeight());
            assertTrue(magenta > 50, type + " magenta=" + magenta);
            assertTrue(cyan > 50, type + " cyan=" + cyan);
        }
    }

    @Test
    void pieWithSeriesExpressionStillRenders() throws Exception {
        Map<String, Object> def = chartDef("PIE");
        @SuppressWarnings("unchecked")
        Map<String, Object> chart = (Map<String, Object>) ((Map<String, Object>) ((List<?>) ((Map<String, Object>) ((List<?>) def.get("bands")).get(0)).get("elements")).get(0)).get("chart");
        chart.put("seriesExpression", fld("region"));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        byte[] png = renderer.render(def, chartRows(), Map.of(),
                JasperReportRenderer.Format.PNG);
        System.out.println("B4 pie+series png=" + png.length);
        assertTrue(png.length > 1000);
    }

    private Map<String, Object> chartDef(String type) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "b4chart" + type.toLowerCase());
        def.put("name", "B4 chart");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale", "maxRows", 1000, "fields", List.of(
                        field("region", "STRING"),
                        field("month", "STRING"),
                        field("day", "DATE"),
                        field("qty", "NUMBER"),
                        field("amount", "MONEY"))));
        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("chartType", type);
        chart.put("title", "B4 " + type);
        chart.put("categoryExpression", fld("SCATTER".equals(type)
                ? "qty" : "TIME_SERIES".equals(type) ? "day" : "month"));
        chart.put("valueExpression", fld("amount"));
        if (!"PIE".equals(type) && !"DOUGHNUT".equals(type)) {
            chart.put("seriesExpression", fld("region"));
        }
        chart.put("showLegend", true);
        chart.put("showDataLabels", false);
        chart.put("seriesColors", List.of("#ff00ff", "#00ffff"));
        Map<String, Object> el = el("chart1", "CHART", 0, 0, 170, 90,
                Map.of("chart", chart));
        def.put("bands", List.of(
                band("title", "TITLE", null, 100, List.of(el)),
                band("detail", "DETAIL", null, 6, List.of())));
        return def;
    }

    private static List<Map<String, Object>> chartRows() {
        return List.of(
                chartRow("Bac", "01", LocalDate.of(2026, 1, 1), 2, 100),
                chartRow("Nam", "01", LocalDate.of(2026, 1, 1), 3, 300),
                chartRow("Bac", "02", LocalDate.of(2026, 2, 1), 5, 500),
                chartRow("Nam", "02", LocalDate.of(2026, 2, 1), 7, 700));
    }

    private static Map<String, Object> chartRow(String region,
            String month, LocalDate day, int qty, int amount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("region", region);
        row.put("month", month);
        row.put("day", day);
        row.put("qty", new BigDecimal(qty));
        row.put("amount", new BigDecimal(amount));
        return row;
    }

    private static long nearPixels(BufferedImage image, int r, int g,
            int b) {
        long n = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                if (Math.abs(((rgb >> 16) & 255) - r) < 40
                        && Math.abs(((rgb >> 8) & 255) - g) < 40
                        && Math.abs((rgb & 255) - b) < 40) {
                    n++;
                }
            }
        }
        return n;
    }

    private static int count(String text, String marker) {
        int n = 0;
        int i = 0;
        while ((i = text.indexOf(marker, i)) >= 0) {
            n++;
            i += marker.length();
        }
        return n;
    }

    private static String printText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (JRPrintPage page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out.toString();
    }

    private static void collect(List<JRPrintElement> elements,
            StringBuilder out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                if (text.getFullText() != null) {
                    out.append(text.getFullText()).append(" | ");
                }
            } else if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> spec(Map<String, Object> el) {
        return (Map<String, Object>) el.get("table");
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

    private static Map<String, Object> field(String key, String type) {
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

    private static Map<String, Object> band(String key, String kind,
            String groupKey, double height,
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
        Map<String, Object> element = el(key, "TABLE", 0, 0, 186, 6,
                Map.of());
        element.put("table", table);
        return element;
    }

    private static Map<String, Object> titleBand() {
        return band("title", "TITLE", null, 10, List.of(
                el("doc", "TEXT", 0, 0, 186, 7,
                        Map.of("text", "BANG KE"))));
    }

    private static Map<String, Object> baseDef(String key) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", key);
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(field("itemName", "STRING"),
                field("amount", "MONEY")));
        def.put("dataset", dataset);
        return def;
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static Map<String, Object> row(String item, String amount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("itemName", item);
        row.put("amount", bd(amount));
        return row;
    }
}
