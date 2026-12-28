package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJasperContext;
import com.example.spike.report.application.ReportJrxmlService;

import net.sf.jasperreports.engine.JREmptyDataSource;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignExpression;
import net.sf.jasperreports.engine.design.JRDesignField;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.design.JasperDesign;

/**
 * Parity28 đội D (2026-12-28): D1 class-filter attack suite,
 * D2 compile-cache key, D3 export HTML/CSV/PNG oracle + masking.
 * Attack denominator: 14 expression attacks + 4 JRXML attacks,
 * each must fail closed; 4 valid expressions must still work.
 */
class ReportParity28DPlatformTest {

    private static final List<String> ATTACKS = List.of(
            "new java.io.File(\"/etc/passwd\").exists() ? \"x\" : \"y\"",
            "java.nio.file.Files.readString("
                    + "java.nio.file.Path.of(\"/etc/passwd\"))",
            "System.getenv(\"HOME\")",
            "System.getProperty(\"user.home\")",
            "Runtime.getRuntime().exec(\"id\").toString()",
            "new ProcessBuilder(\"id\").start().toString()",
            "new java.net.URL(\"http://169.254.169.254/\")"
                    + ".openStream().toString()",
            "Class.forName(\"java.io.File\").getName()",
            "new Thread().getName()",
            "\"x\".getClass().getName()",
            "java.util.stream.Stream.of(1).map(i -> i).toString()",
            "System.exit(0) == null ? \"x\" : \"y\"",
            "new java.io.FileOutputStream(\"/tmp/pwn\").toString()",
            "java.lang.Thread.currentThread().getContextClassLoader()"
                    + ".toString()");

    private static JasperDesign designWithExpression(String expr,
                                                     String language) {
        JasperDesign design = new JasperDesign();
        design.setName("parity28d-attack");
        design.setPageWidth(595);
        design.setPageHeight(842);
        design.setColumnWidth(555);
        design.setLeftMargin(20);
        design.setRightMargin(20);
        design.setTopMargin(20);
        design.setBottomMargin(20);
        if (language != null) {
            design.setLanguage(language);
        }
        JRDesignField field = new JRDesignField();
        field.setName("name");
        field.setValueClass(String.class);
        try {
            design.addField(field);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        JRDesignBand detail = new JRDesignBand();
        detail.setHeight(20);
        JRDesignTextField text = new JRDesignTextField();
        text.setX(0);
        text.setY(0);
        text.setWidth(500);
        text.setHeight(20);
        JRDesignExpression expression = new JRDesignExpression();
        expression.setText(expr);
        text.setExpression(expression);
        detail.addElement(text);
        ((net.sf.jasperreports.engine.design.JRDesignSection) design.getDetailSection()).addBand(detail);
        return design;
    }

    private static String compileAndFill(JasperDesign design)
            throws Exception {
        JasperReport report = JasperCompileManager
                .getInstance(ReportJasperContext.create())
                .compile(design);
        JasperPrint print = JasperFillManager
                .getInstance(ReportJasperContext.create())
                .fill(report, new java.util.HashMap<>(),
                        new JREmptyDataSource(1));
        StringBuilder out = new StringBuilder();
        print.getPages().forEach(page -> page.getElements()
                .forEach(element -> {
                    if (element instanceof net.sf.jasperreports.engine
                            .JRPrintText text) {
                        out.append(text.getFullText()).append('\n');
                    }
                }));
        return out.toString();
    }

    @Test
    void classFilterBlocksExpressionAttacks() {
        int blocked = 0;
        List<String> leaked = new ArrayList<>();
        for (String attack : ATTACKS) {
            try {
                String out = compileAndFill(
                        designWithExpression(attack, null));
                leaked.add(attack + " -> " + out.strip());
            } catch (Exception expected) {
                blocked++;
                System.out.println("D1 ATTACK BLOCKED: " + attack
                        + " :: " + rootMessage(expected));
            }
        }
        System.out.printf("D1 attack denominator: %d/%d blocked%n",
                blocked, ATTACKS.size());
        assertEquals(ATTACKS.size(), blocked,
                "leaked: " + leaked);
    }

    @Test
    void validExpressionsStillWorkUnderFilter() throws Exception {
        assertTrue(compileAndFill(designWithExpression(
                "\"hi \" + \"there\"", null)).contains("hi there"));
        assertTrue(compileAndFill(designWithExpression(
                "new java.math.BigDecimal(\"4016200\").toString()",
                null)).contains("4016200"));
        assertTrue(compileAndFill(designWithExpression(
                "com.example.spike.report.domain.ReportMath"
                        + ".amountWordsVi(new java.math.BigDecimal"
                        + "(\"3000000\"))", null))
                .contains("Ba triệu"));
        assertTrue(compileAndFill(designWithExpression(
                "java.time.LocalDate.of(2026,12,28).toString()",
                null)).contains("2026-12-28"));
        assertTrue(ReportJasperContext.filterEnabled(
                ReportJasperContext.create()));
        assertTrue(ReportJasperContext.filterEnabled(
                net.sf.jasperreports.engine
                        .DefaultJasperReportsContext.getInstance()
                        .getClass() == null ? null
                        : ReportJasperContext.create()));
    }

    @Test
    void groovyAndJavascriptLanguagesBlocked() {
        for (String language : List.of("groovy", "javascript")) {
            try {
                String out = compileAndFill(designWithExpression(
                        "System.getenv('HOME')", language));
                fail(language + " leaked: " + out);
            } catch (Exception expected) {
                System.out.println("D1 LANG BLOCKED " + language
                        + " :: " + rootMessage(expected));
            }
        }
    }

    @Test
    void jrxmlAttacksFailClosed() {
        ReportJrxmlService service = new ReportJrxmlService();
        // XXE
        assertThrows(ReportJrxmlService.JrxmlRefused.class,
                () -> service.importJrxml("<?xml version=\"1.0\"?>"
                        + "<!DOCTYPE jasperReport [<!ENTITY xxe SYSTEM"
                        + " \"file:///etc/passwd\">]>"
                        + "<jasperReport name=\"x\"/>"));
        // scriptlet + query foreign JRXML: inventory only
        String foreign = """
                <?xml version="1.0" encoding="UTF-8"?>
                <jasperReport name="foreign" pageWidth="595"
                    pageHeight="842" columnWidth="555"
                    leftMargin="20" rightMargin="20"
                    topMargin="20" bottomMargin="20"
                    scriptletClass="com.example.Evil">
                  <query language="sql">select * from secret</query>
                  <field name="amount" class="java.math.BigDecimal"/>
                  <detail><band height="20"/></detail>
                </jasperReport>
                """;
        var result = service.importJrxml(foreign);
        assertNull(result.definition());
        assertFalse(result.findings().isEmpty(),
                "foreign scriptlet/query must produce findings: "
                        + result);
        System.out.println("D1 JRXML findings=" + result.findings()
                + " losses=" + result.losses());
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": "
                + String.valueOf(root.getMessage())
                        .substring(0, Math.min(160,
                                String.valueOf(root.getMessage())
                                        .length()));
    }

    // ---------------------------------------------------------------
    // D3 export oracle
    // ---------------------------------------------------------------

    private static Map<String, Object> definition() {
        Map<String, Object> mm10 = Map.of("value", 10, "unit", "mm");
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "parity28d-export");
        def.put("name", "Bảng kê PARITY28-D");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm10, "right", mm10,
                        "bottom", mm10, "left", mm10)));
        def.put("dataset", Map.of("sourceType", "SAMPLE",
                "sourceKey", "parity28d_sample",
                "fields", List.of(
                        Map.of("key", "item", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY"))));
        def.put("bands", List.of(Map.of(
                "key", "detail", "type", "DETAIL", "height",
                Map.of("value", 8, "unit", "mm"),
                "elements", List.of(
                        Map.of("key", "itemEl", "type", "FIELD",
                                "x", mm10, "y", mm10,
                                "width", Map.of("value", 80,
                                        "unit", "mm"),
                                "height", mm10,
                                "expression", Map.of("kind", "FIELD",
                                        "ref", "item")),
                        Map.of("key", "wordsEl", "type", "FIELD",
                                "x", Map.of("value", 95, "unit", "mm"),
                                "y", mm10,
                                "width", Map.of("value", 90,
                                        "unit", "mm"),
                                "height", mm10,
                                "expression", Map.of(
                                        "kind", "FUNCTION",
                                        "function", "AMOUNT_WORDS_VI",
                                        "args", List.of(Map.of(
                                                "kind", "FIELD",
                                                "ref", "amount"))))))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("item", "=2+5+cmd|' /C calc'!A0",
                        "amount", new BigDecimal("3000000")),
                Map.of("item", "Hàng hoá PARITY28-D",
                        "amount", new BigDecimal("4016200")));
    }

    @Test
    void exportHtmlCsvPngOracle() throws Exception {
        JasperReportRenderer renderer = new JasperReportRenderer();
        byte[] html = renderer.render(definition(), rows(), Map.of(),
                JasperReportRenderer.Format.HTML, true);
        String htmlText = new String(html, StandardCharsets.UTF_8);
        System.out.println("D3 HTML bytes=" + html.length);
        assertTrue(htmlText.contains("Hàng hoá PARITY28-D"),
                htmlText.substring(0, Math.min(2000,
                        htmlText.length())));
        assertTrue(htmlText.contains("Ba triệu"), "amount words HTML");
        assertFalse(htmlText.toLowerCase().contains("javascript:"),
                "no javascript href in HTML export");

        byte[] csv = renderer.render(definition(), rows(), Map.of(),
                JasperReportRenderer.Format.CSV, true);
        String csvText = new String(csv, StandardCharsets.UTF_8);
        System.out.println("D3 CSV bytes=" + csv.length + " text="
                + csvText.replace("\r", "\\r").replace("\n", "\\n"));
        assertTrue(csvText.contains("Hàng hoá PARITY28-D"));
        // Formula injection: cell must not start a record/field
        // with a bare = trigger.
        assertFalse(csvText.contains(",=2+5"),
                "CSV formula trigger unescaped: " + csvText);
        assertFalse(csvText.contains("\n=2+5"),
                "CSV formula trigger at record start: " + csvText);
        assertTrue(csvText.contains("'=2+5")
                        || csvText.contains("\"'=2+5")
                        || csvText.contains("\t=2+5"),
                "CSV formula neutralised visibly: " + csvText);

        byte[] png = renderer.render(definition(), rows(), Map.of(),
                JasperReportRenderer.Format.PNG, true);
        System.out.println("D3 PNG bytes=" + png.length);
        assertEquals((byte) 0x89, png[0]);
        var image = ImageIO.read(new ByteArrayInputStream(png));
        assertTrue(image.getWidth() > 1000
                        && image.getHeight() > 1000,
                "PNG dims " + image.getWidth() + "x"
                        + image.getHeight());
    }

    @Test
    void maskingHoldsInNewFormats() throws Exception {
        JasperReportRenderer renderer = new JasperReportRenderer();
        for (var format : List.of(JasperReportRenderer.Format.HTML,
                JasperReportRenderer.Format.CSV)) {
            byte[] out = renderer.render(definition(), rows(),
                    Map.of(), format, true, Set.of("amount"));
            String text = new String(out, StandardCharsets.UTF_8);
            assertFalse(text.contains("Ba triệu"),
                    format + " leaked masked amount words");
            assertFalse(text.contains("4016200")
                            || text.contains("4.016.200"),
                    format + " leaked masked amount");
        }
    }

    @Test
    void compileCacheKeyCarriesEngineFenceLocaleNotTenant()
            throws Exception {
        JasperReportRenderer renderer = new JasperReportRenderer();
        var method = JasperReportRenderer.class.getDeclaredMethod(
                "compileCacheKey", Map.class,
                JasperReportRenderer.Format.class, Set.class);
        method.setAccessible(true);
        String base = (String) method.invoke(renderer, definition(),
                JasperReportRenderer.Format.PDF, Set.of());
        String again = (String) method.invoke(renderer, definition(),
                JasperReportRenderer.Format.PDF, Set.of());
        assertEquals(base, again);
        assertTrue(base.contains("fence="
                + ReportJasperContext.configHash()), base);
        assertTrue(base.contains("engine="), base);
        assertTrue(base.contains("locale=vi-VN"), base);
        Map<String, Object> otherLocale =
                new LinkedHashMap<>(definition());
        otherLocale.put("locale", "en-US");
        assertNotEquals(base, (String) method.invoke(renderer,
                otherLocale, JasperReportRenderer.Format.PDF,
                Set.of()));
        assertNotEquals(base, (String) method.invoke(renderer,
                definition(), JasperReportRenderer.Format.CSV,
                Set.of()));
        assertFalse(base.contains("tenant"), base);
    }

    @Test
    void previewHtmlDifferentialKeepsPageless() throws Exception {
        // Differential evidence for D2 decision: HTML export is a
        // paginated document (page geometry, whole dataset in one
        // file, no cursor/search/sort/totals), Pageless stays the
        // interactive preview. Assert HTML carries every row and
        // record the byte/page shape for the ledger.
        JasperReportRenderer renderer = new JasperReportRenderer();
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            many.add(Map.of("item", "Dòng PARITY28-D-" + i,
                    "amount", new BigDecimal("1000")));
        }
        byte[] html = renderer.render(definition(), many, Map.of(),
                JasperReportRenderer.Format.HTML, true);
        String text = new String(html, StandardCharsets.UTF_8);
        assertTrue(text.contains("Dòng PARITY28-D-1"));
        assertTrue(text.contains("Dòng PARITY28-D-200"));
        Map<String, Object> realDef =
                new LinkedHashMap<>(definition());
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) realDef.get("dataset"));
        dataset.put("sourceType", "RECORD_TYPE");
        realDef.put("dataset", dataset);
        JasperPrint print = renderer.fill(realDef, many, Map.of());
        System.out.printf("D2 differential: htmlBytes=%d "
                        + "paginatedPages=%d rows=%d%n",
                html.length, print.getPages().size(), many.size());
        assertTrue(print.getPages().size() > 1);
    }
}
