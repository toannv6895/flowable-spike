package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportLayoutTrace;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0 integrator regression (2026-12-25): QA major findings after merging
 * columns/DAG/QA — table header repeat/first/none, page-header/summary
 * overlap order, percentage denominator (final total), group orphan
 * header/footer, metadata-only layout trace.
 */
class ReportP0IntegrateRegressionTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> base(String key) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("key", key);
        d.put("name", "P0 integrate");
        d.put("locale", "vi-VN");
        d.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        return d;
    }

    private static Map<String, Object> el(String key, String type,
                                          String text, double x, double w,
                                          String format,
                                          Map<String, Object> expr) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        if (text != null) {
            e.put("text", text);
        }
        e.put("x", mm(x));
        e.put("y", mm(0));
        e.put("width", mm(w));
        e.put("height", mm(6));
        if (format != null) {
            e.put("format", format);
        }
        if (expr != null) {
            e.put("expression", expr);
        }
        return e;
    }

    private static Map<String, Object> band(String key, String type,
                                            double h, List<?> els) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key);
        b.put("type", type);
        b.put("height", mm(h));
        b.put("elements", els);
        return b;
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> vref(String ref) {
        return Map.of("kind", "VARIABLE", "ref", ref);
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

    private static List<String> texts(JasperPrint print, int page) {
        List<JRPrintText> texts = new ArrayList<>();
        collectTexts(print.getPages().get(page).getElements(),
                texts);
        return texts.stream().map(JRPrintText::getFullText)
                .toList();
    }

    private static Map<String, Object> tableDef(String key,
                                                Map<String, Object> tableProps,
                                                boolean pageHeader,
                                                boolean summary) {
        Map<String, Object> d = base(key);
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "code", "label", "code",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "amount",
                                "type", "MONEY"))));
        Map<String, Object> table = el("tbl", "TABLE", null, 0, 186,
                null, null);
        Map<String, Object> props = new LinkedHashMap<>(tableProps);
        // Header-mode/order geometry oracle is flatten
        // lowering; absent defaults to NATIVE now.
        props.putIfAbsent("engine", "FLATTEN");
        props.put("columns", List.of(
                Map.of("key", "code", "label", "HDRCODE", "width", mm(100),
                        "expression", fld("code")),
                Map.of("key", "amount", "label", "HDRAMT", "width", mm(86),
                        "align", "RIGHT", "format", "#,##0",
                        "expression", fld("amount"),
                        "footerExpression", Map.of("kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(fld("amount"))))));
        table.put("table", props);
        List<Object> bands = new ArrayList<>();
        bands.add(band("title", "TITLE", 10,
                List.of(el("t", "TEXT", "TITLEX", 0, 186, null, null))));
        if (pageHeader) {
            bands.add(band("ph", "PAGE_HEADER", 10,
                    List.of(el("phx", "TEXT", "PAGEHDRX", 0, 186,
                            null, null))));
        }
        bands.add(band("detail", "DETAIL", 6, List.of(table)));
        if (summary) {
            bands.add(band("summary", "SUMMARY", 10,
                    List.of(el("sx", "TEXT", "SUMMARYX", 0, 186,
                            null, null))));
        }
        d.put("bands", bands);
        return d;
    }

    private static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", String.format("ROW-%04d", i));
            row.put("amount", new BigDecimal(i));
            rows.add(row);
        }
        return rows;
    }

    private static int headerPages(JasperPrint print) {
        int count = 0;
        for (int i = 0; i < print.getPages().size(); i++) {
            if (texts(print, i).contains("HDRCODE")) {
                count++;
            }
        }
        return count;
    }

    @Test
    void repeatHeaderFalsePrintsHeaderOnFirstPageOnly() throws Exception {
        JasperPrint print = new JasperReportRenderer().fill(
                tableDef("p0-first", Map.of("repeatHeader", false),
                        true, false),
                rows(200), Map.of());
        assertTrue(print.getPages().size() > 1);
        assertEquals(1, headerPages(print),
                "repeatHeader=false: header only on first page");
        assertTrue(texts(print, 0).contains("HDRCODE"));
        // Page header itself still repeats.
        assertTrue(texts(print, 1).contains("PAGEHDRX"));
    }

    @Test
    void headerModeNoneAndRepeat() throws Exception {
        JasperPrint none = new JasperReportRenderer().fill(
                tableDef("p0-none",
                        Map.of("repeatHeader", true, "headerMode", "NONE"),
                        false, false),
                rows(200), Map.of());
        assertEquals(0, headerPages(none), "headerMode=NONE");

        JasperPrint repeat = new JasperReportRenderer().fill(
                tableDef("p0-repeat",
                        Map.of("repeatHeader", false,
                                "headerMode", "REPEAT"),
                        false, false),
                rows(200), Map.of());
        assertEquals(repeat.getPages().size(), headerPages(repeat),
                "headerMode=REPEAT wins over legacy boolean");

        Map<String, Object> bogus = tableDef("p0-bogus",
                Map.of("repeatHeader", true, "headerMode", "BOGUS"),
                false, false);
        assertFalse(new ReportDefinitionValidator().validate(bogus)
                .isEmpty(), "validator rejects unknown headerMode");
    }

    @Test
    void pageHeaderAboveColumnHeaderAndTotalAboveSummary()
            throws Exception {
        JasperPrint print = new JasperReportRenderer().fill(
                tableDef("p0-overlap", Map.of("repeatHeader", true),
                        true, true),
                rows(3), Map.of());
        Map<String, JRPrintElement> byText = new HashMap<>();
        for (JRPrintElement e : print.getPages().get(0).getElements()) {
            if (e instanceof JRPrintText t) {
                byText.put(t.getFullText(), e);
            }
        }
        JRPrintElement pageHeader = byText.get("PAGEHDRX");
        JRPrintElement columnHeader = byText.get("HDRCODE");
        JRPrintElement summary = byText.get("SUMMARYX");
        JRPrintElement total = byText.get("6");
        assertTrue(pageHeader.getY() + pageHeader.getHeight()
                        <= columnHeader.getY(),
                "page header must not overlap column header: "
                        + pageHeader.getY() + "+" + pageHeader.getHeight()
                        + " vs " + columnHeader.getY());
        // Closing order (RG-ORD-001, designer E2E invoice C):
        // table footer total first, authored SUMMARY closing
        // below it, never overlapping.
        assertTrue(total.getY() + total.getHeight() <= summary.getY(),
                "table total must sit above summary closing: "
                        + total.getY() + "+" + total.getHeight()
                        + " vs " + summary.getY());
    }

    private static Map<String, Object> variable(String key, String calc,
                                                String reset, String group,
                                                String eval,
                                                Map<String, Object> expr) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("key", key);
        v.put("calculation", calc);
        v.put("resetScope", reset);
        if (group != null) {
            v.put("resetGroup", group);
        }
        if (eval != null) {
            v.put("evaluationTime", eval);
        }
        v.put("expression", expr);
        return v;
    }

    private static Map<String, Object> groupDef(String key,
                                                boolean pctVariable) {
        Map<String, Object> d = base(key);
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 1000,
                "sort", List.of(Map.of("field", "grp",
                        "direction", "ASC")),
                "fields", List.of(
                        Map.of("key", "grp", "label", "grp",
                                "type", "STRING"),
                        Map.of("key", "code", "label", "code",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "amount",
                                "type", "MONEY"))));
        d.put("groups", List.of(Map.of("key", "byGrp", "field", "grp",
                "repeatHeader", false)));
        Map<String, Object> divide = Map.of("kind", "BINARY",
                "operator", "DIVIDE",
                "args", List.of(vref("grpSum"), vref("grand")));
        List<Map<String, Object>> variables = new ArrayList<>(List.of(
                variable("grpSum", "SUM", "GROUP", "byGrp", "GROUP",
                        fld("amount")),
                variable("grand", "SUM", "REPORT", null, "REPORT",
                        fld("amount"))));
        if (pctVariable) {
            variables.add(variable("pct", "NONE", "REPORT", null,
                    "REPORT", divide));
        }
        d.put("variables", variables);
        Map<String, Object> gh = band("gh", "GROUP_HEADER", 8,
                List.of(el("g", "FIELD", null, 0, 60, null, fld("grp"))));
        gh.put("groupKey", "byGrp");
        Map<String, Object> gf = band("gf", "GROUP_FOOTER", 8, List.of(
                el("l", "TEXT", "SUB", 0, 30, null, null),
                el("s", "FIELD", null, 30, 30, "#,##0", vref("grpSum")),
                el("p", "FIELD", null, 70, 30, "0.00%",
                        pctVariable ? vref("pct") : divide)));
        gf.put("groupKey", "byGrp");
        d.put("bands", List.of(gh,
                band("detail", "DETAIL", 6,
                        List.of(el("cd", "FIELD", null, 0, 60, null,
                                fld("code")))),
                gf,
                band("summary", "SUMMARY", 8,
                        List.of(el("gt", "FIELD", null, 0, 40, "#,##0",
                                vref("grand"))))));
        return d;
    }

    private static List<Map<String, Object>> groupRows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        Object[][] data = {{"GRP-A", "A1", 10}, {"GRP-A", "A2", null},
                {"GRP-A", "A3", 20}, {"GRP-B", "B1", 70}};
        for (Object[] x : data) {
            Map<String, Object> row = new HashMap<>();
            row.put("grp", x[0]);
            row.put("code", x[1]);
            row.put("amount", x[2] == null ? null
                    : new BigDecimal((Integer) x[2]));
            rows.add(row);
        }
        return rows;
    }

    @Test
    void percentageUsesFinalGrandTotalDenominator() throws Exception {
        for (boolean pctVariable : new boolean[]{false, true}) {
            JasperPrint print = new JasperReportRenderer().fill(
                    groupDef("p0-pct-" + pctVariable, pctVariable),
                    groupRows(), Map.of());
            List<String> page = texts(print, 0);
            assertTrue(page.contains("30,00%"),
                    "group A 30/100 pctVariable=" + pctVariable
                            + ": " + page);
            assertTrue(page.contains("70,00%"),
                    "group B 70/100 pctVariable=" + pctVariable
                            + ": " + page);
            assertFalse(page.contains("100,00%"),
                    "running denominator must not appear: " + page);
        }
    }

    @Test
    void groupHeaderAndFooterAreNotOrphaned() throws Exception {
        for (int first : new int[]{38, 39, 40, 41, 42, 43, 44, 45}) {
            Map<String, Object> d = base("p0-orphan-" + first);
            d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                    "sourceKey", "x", "maxRows", 1000,
                    "sort", List.of(Map.of("field", "grp",
                            "direction", "ASC")),
                    "fields", List.of(
                            Map.of("key", "grp", "label", "grp",
                                    "type", "STRING"),
                            Map.of("key", "code", "label", "code",
                                    "type", "STRING"))));
            d.put("groups", List.of(Map.of("key", "byGrp", "field",
                    "grp", "repeatHeader", false)));
            Map<String, Object> gh = band("gh", "GROUP_HEADER", 8,
                    List.of(el("g", "FIELD", null, 0, 60, null,
                            fld("grp"))));
            gh.put("groupKey", "byGrp");
            Map<String, Object> gf = band("gf", "GROUP_FOOTER", 8,
                    List.of(el("l", "TEXT", "GFEND", 0, 60, null, null)));
            gf.put("groupKey", "byGrp");
            d.put("bands", List.of(gh,
                    band("detail", "DETAIL", 6,
                            List.of(el("cd", "FIELD", null, 0, 60, null,
                                    fld("code")))),
                    gf));
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 1; i <= first; i++) {
                rows.add(Map.of("grp", "GRP-A", "code", "A-" + i));
            }
            for (int i = 1; i <= 5; i++) {
                rows.add(Map.of("grp", "GRP-B", "code", "B-" + i));
            }
            JasperPrint print = new JasperReportRenderer()
                    .fill(d, rows, Map.of());
            for (int page = 0; page < print.getPages().size(); page++) {
                List<String> pageTexts = texts(print, page);
                String last = pageTexts.get(pageTexts.size() - 1);
                assertFalse("GRP-B".equals(last),
                        "group header orphaned at page bottom, first="
                                + first + " page=" + page);
                assertFalse(page > 0 && "GFEND".equals(pageTexts.get(0)),
                        "group footer orphaned at page top, first="
                                + first + " page=" + page
                                + " texts=" + pageTexts);
            }
        }
    }

    @Test
    void layoutTraceIsMetadataOnly() throws Exception {
        JasperPrint print = new JasperReportRenderer().fill(
                tableDef("p0-trace", Map.of("repeatHeader", true),
                        false, false),
                rows(3), Map.of());
        ReportLayoutTrace.Trace trace = ReportLayoutTrace.from(print);
        assertEquals(print.getPages().size(), trace.pageCount());
        assertTrue(trace.elementCount() > 0);
        assertFalse(trace.truncated());
        String rendered = trace.toString();
        assertFalse(rendered.contains("ROW-0001"),
                "trace must not contain data values");
        assertFalse(rendered.contains("HDRCODE"),
                "trace must not contain element text");
        assertTrue(trace.elements().stream()
                .allMatch(e -> e.width() > 0 && e.height() > 0));
    }
}
