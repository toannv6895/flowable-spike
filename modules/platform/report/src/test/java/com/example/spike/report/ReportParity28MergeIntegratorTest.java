package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.application.ReportSpiRegistry;
import com.example.spike.report.domain.ReportDefinitionValidator;

/**
 * Integrator composition regressions (parity28 merge): SPI
 * amount-words total semantics, JRXML SPI x foreign-table
 * lowering, TOC x multi-table data-export fence. Each test
 * pins a merge-conflict resolution so a later merge cannot
 * silently drop one team's semantics.
 */
class ReportParity28MergeIntegratorTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(int value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> baseDef(String key) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", key.toUpperCase());
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(10), "right", mm(10),
                        "bottom", mm(10), "left", mm(10))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "merge_sample", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "itemName", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY"))));
        return def;
    }

    private static Map<String, Object> spiElement(
            Map<String, Object> properties) {
        return Map.of("key", "wordsSpi", "type", "SPI",
                "x", mm(0), "y", mm(0), "width", mm(170),
                "height", mm(8),
                "spi", Map.of("key", "amount-words-vi",
                        "version", 1, "properties", properties));
    }

    private static Map<String, Object> band(String key, String type,
            int height, List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        band.put("height", mm(height));
        band.put("elements", elements);
        return band;
    }

    private String html(Map<String, Object> def,
            List<Map<String, Object>> rows) throws Exception {
        return new String(renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.HTML, true),
                StandardCharsets.UTF_8);
    }

    @Test
    void amountWordsSpiInSummaryReadsReportTotal()
            throws Exception {
        new ReportSpiRegistry();
        Map<String, Object> def = baseDef("merge-spi-total");
        def.put("bands", List.of(
                band("detail", "DETAIL", 8, List.of()),
                band("summary", "SUMMARY", 12, List.of(spiElement(
                        Map.of("field", "amount",
                                "suffix", " đồng"))))));
        String text = html(def, List.of(
                Map.of("itemName", "A",
                        "amount", new BigDecimal("3000000")),
                Map.of("itemName", "B",
                        "amount", new BigDecimal("1016200"))));
        assertTrue(text.contains(
                "Bốn triệu không trăm mười sáu nghìn hai trăm đồng"),
                "summary SPI must read the 4.016.200 total: " + text);
        assertFalse(text.contains("Ba triệu đồng"),
                "first-row words must not print: " + text);
    }

    @Test
    void amountWordsSpiRowScopeAndDetailKeepRowSemantics()
            throws Exception {
        new ReportSpiRegistry();
        Map<String, Object> detail = baseDef("merge-spi-row");
        detail.put("bands", List.of(band("detail", "DETAIL", 8,
                List.of(spiElement(Map.of("field", "amount",
                        "suffix", " đồng"))))));
        String rowText = html(detail, List.of(
                Map.of("itemName", "A",
                        "amount", new BigDecimal("3000000"))));
        assertTrue(rowText.contains("Ba triệu đồng"), rowText);

        Map<String, Object> summaryRow = baseDef("merge-spi-row2");
        summaryRow.put("bands", List.of(
                band("detail", "DETAIL", 8, List.of()),
                band("summary", "SUMMARY", 12, List.of(spiElement(
                        Map.of("field", "amount", "suffix", " đồng",
                                "scope", "ROW"))))));
        String summaryText = html(summaryRow, List.of(
                Map.of("itemName", "A",
                        "amount", new BigDecimal("3000000")),
                Map.of("itemName", "B",
                        "amount", new BigDecimal("1016200"))));
        assertFalse(summaryText.contains(
                "Bốn triệu không trăm mười sáu nghìn"),
                "explicit ROW scope must not total: " + summaryText);

        Map<String, Object> bad = baseDef("merge-spi-bad");
        bad.put("bands", List.of(band("summary", "SUMMARY", 12,
                List.of(spiElement(Map.of("field", "amount",
                        "scope", "EVERYTHING"))))));
        assertThrows(IllegalArgumentException.class,
                () -> new ReportSpiRegistry().expand(bad, null),
                "unknown scope refuses fail-closed");
    }

    @Test
    void jrxmlExportLowersSpiAndForeignTableTogether() {
        new ReportSpiRegistry();
        Map<String, Object> def = baseDef("merge-jrxml-spi-foreign");
        Map<String, Object> t1 = tableEl("bang1", "amount");
        Map<String, Object> t2 = tableEl("bang2", "cost");
        @SuppressWarnings("unchecked")
        Map<String, Object> spec2 = (Map<String, Object>)
                t2.get("table");
        Map<String, Object> spec2copy = new LinkedHashMap<>(spec2);
        spec2copy.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "dept_cost", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "dept", "label", "Phòng ban",
                                "type", "STRING"),
                        Map.of("key", "cost", "label", "Chi phí",
                                "type", "MONEY"))));
        spec2copy.put("columns", List.of(
                column("dept", "Phòng ban", 90, null),
                column("cost", "Chi phí", 50, "cost")));
        t2 = new LinkedHashMap<>(t2);
        t2.put("table", spec2copy);
        t2.put("y", mm(40));
        def.put("bands", List.of(
                band("detail", "DETAIL", 68, List.of(t1, t2)),
                band("summary", "SUMMARY", 12, List.of(spiElement(
                        Map.of("field", "amount",
                                "suffix", " đồng"))))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        var exported = new ReportJrxmlService().exportJrxml(def);
        assertTrue(exported.jrxml().contains("spiTotal_wordsSpi"),
                "JRXML design carries the SPI total variable: "
                        + exported.jrxml().length());
        var imported = new ReportJrxmlService()
                .importJrxml(exported.jrxml());
        assertTrue(imported.definition() != null
                && imported.definition().toString()
                        .contains("amount-words-vi"),
                "round-trip keeps SPI: " + imported.findings());
    }

    @Test
    void tocMultiTableCsvIsLabelOnlyAndSanitised()
            throws Exception {
        new ReportSpiRegistry();
        Map<String, Object> def = baseDef("merge-toc-multi");
        Map<String, Object> toc = Map.of(
                "key", "toc1", "type", "TOC",
                "x", mm(0), "y", mm(0), "width", mm(170),
                "height", mm(16),
                "toc", Map.of("maxLevel", 2, "entries", List.of(
                        Map.of("label", "Chương một", "level", 1,
                                "anchorKey", "bang1"))));
        Map<String, Object> t1 = tableEl("bang1", "amount");
        Map<String, Object> t2 = tableEl("bang2", "cost");
        @SuppressWarnings("unchecked")
        Map<String, Object> spec2 = new LinkedHashMap<>(
                (Map<String, Object>) t2.get("table"));
        spec2.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "dept_cost", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "dept", "label", "Phòng ban",
                                "type", "STRING"),
                        Map.of("key", "cost", "label", "Chi phí",
                                "type", "MONEY"))));
        spec2.put("columns", List.of(
                column("dept", "Phòng ban", 90, null),
                column("cost", "Chi phí", 50, "cost")));
        t2 = new LinkedHashMap<>(t2);
        t2.put("table", spec2);
        t2.put("y", mm(40));
        def.put("bands", List.of(
                band("title", "TITLE", 20, List.of(toc)),
                band("detail", "DETAIL", 68, List.of(t1, t2))));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
        Map<String, JasperReportRenderer.TableInput> tables =
                Map.of("bang2",
                        new JasperReportRenderer.TableInput(
                                List.of(Map.of("dept", "=2+5",
                                        "cost",
                                        new BigDecimal("750000"))),
                                Set.of()));
        String csv = new String(renderer.render(def,
                List.of(Map.of("itemName", "Bút bi",
                        "amount", new BigDecimal("100000"))),
                Map.of(), JasperReportRenderer.Format.CSV, false,
                Set.of(), Map.of(), tables),
                StandardCharsets.UTF_8);
        assertTrue(csv.contains("Chương một"),
                "TOC label prints in CSV: " + csv);
        assertFalse(csv.contains("Chương một .... 1"),
                "CSV is unpaginated, no fabricated page: " + csv);
        assertFalse(csv.contains("\n=2+5")
                || csv.startsWith("=2+5"),
                "own-dataset table rows formula-sanitised in CSV: "
                        + csv);
        assertTrue(csv.contains("750.000")
                || csv.contains("750000"),
                "second table total in CSV: " + csv);
    }

    private static Map<String, Object> column(String key,
            String label, int width, String sumField) {
        Map<String, Object> col = new LinkedHashMap<>();
        col.put("key", key);
        col.put("label", label);
        col.put("width", mm(width));
        col.put("expression", Map.of("kind", "FIELD", "ref", key));
        if (sumField != null) {
            col.put("align", "RIGHT");
            col.put("format", "#,##0");
            col.put("footerExpression", Map.of("kind", "FUNCTION",
                    "function", "SUM",
                    "args", List.of(Map.of("kind", "FIELD",
                            "ref", sumField))));
        }
        return col;
    }

    private static Map<String, Object> tableEl(String key,
            String moneyField) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("columns", List.of(
                column("itemName", "Tên hàng", 90, null),
                column(moneyField, "Thành tiền", 50, moneyField)));
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(186));
        element.put("height", mm(30));
        element.put("table", table);
        return element;
    }
}
