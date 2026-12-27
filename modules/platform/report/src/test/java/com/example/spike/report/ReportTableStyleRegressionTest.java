package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.JRElement;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.design.JRDesignTextElement;
import net.sf.jasperreports.engine.design.JasperDesign;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Table appearance (UI Gate 2026-12-25): border presets, header colour,
 *  zebra, synthetic STT column, footer spacing, page current/total. */
class ReportTableStyleRegressionTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> definition(
            Map<String, Object> tableProps) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("key", "table-style");
        d.put("name", "Table style");
        d.put("locale", "vi-VN");
        d.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "code", "label", "Mã",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "MONEY"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        Map<String, Object> props = new LinkedHashMap<>(tableProps);
        // Flatten design-structure oracle (band elements,
        // zebra/STT cells): absent would default to NATIVE.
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
        Map<String, Object> pageNumber = new LinkedHashMap<>();
        pageNumber.put("key", "pn");
        pageNumber.put("type", "PAGE_NUMBER");
        pageNumber.put("x", mm(140));
        pageNumber.put("y", mm(0));
        pageNumber.put("width", mm(46));
        pageNumber.put("height", mm(6));
        pageNumber.put("pageNumber", Map.of("mode", "CURRENT_TOTAL"));
        d.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL", "height", mm(6),
                        "elements", List.of(table)),
                Map.of("key", "pf", "type", "PAGE_FOOTER", "height", mm(8),
                        "elements", List.of(pageNumber))));
        return d;
    }

    private static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            rows.add(Map.of("code", "ROW-" + i,
                    "amount", new BigDecimal(i)));
        }
        return rows;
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

    @Test
    void gridHeaderZebraSttAndFooterSpacingCompile() throws Exception {
        Map<String, Object> def = definition(Map.of(
                "repeatHeader", true,
                "style", Map.of(
                        "borderPreset", "GRID",
                        "borderColor", "#94a3b8",
                        "headerBackgroundColor", "#0e7490",
                        "headerColor", "#ffffff",
                        "zebra", true,
                        "footerSpacingMm", 5),
                "rowNumber", Map.of("enabled", true, "scope", "REPORT",
                        "label", "STT", "widthMm", 12)));
        assertTrue(new ReportDefinitionValidator().validate(def).isEmpty());

        JasperDesign design = new JasperDesignCompiler().compile(def);
        JRDesignBand header = (JRDesignBand) design.getPageHeader();
        // Header labels are stretch text fields (literal expression) so
        // long labels in narrow columns wrap instead of clipping.
        JRDesignTextField sttHeader = null;
        for (JRElement e : header.getElements()) {
            if (e instanceof JRDesignTextField t
                    && t.getExpression() != null
                    && t.getExpression().getText().contains("STT")) {
                sttHeader = t;
            }
        }
        assertTrue(sttHeader != null, "STT header cell");
        assertEquals(Color.decode("#0e7490"), sttHeader.getBackcolor());
        assertEquals(Color.WHITE, sttHeader.getForecolor());
        assertTrue(sttHeader.getLineBox().getTopPen().getLineWidth() > 0);
        assertTrue(sttHeader.getLineBox().getLeftPen().getLineWidth() > 0);

        JRDesignBand detail = (JRDesignBand) ((JRDesignSection)
                design.getDetailSection()).getBandsList().get(0);
        assertEquals(3, detail.getElements().length, "STT + 2 columns");
        JRDesignTextElement first = (JRDesignTextElement)
                detail.getElements()[0];
        assertTrue(first.getLineBox().getBottomPen().getLineWidth() > 0);
        assertTrue(design.getStylesMap().keySet().stream()
                .anyMatch(k -> k.startsWith("__table_zebra_")));

        JRDesignBand summary = (JRDesignBand) design.getSummary();
        int footerY = summary.getElements()[0].getY();
        assertEquals(Math.round(5 * 72.0 / 25.4), footerY, 1,
                "footer spacing gap before footer row");

        JasperPrint print = new JasperReportRenderer().fill(
                def, rows(3), Map.of());
        List<String> page = texts(print, 0);
        assertTrue(page.contains("STT"));
        assertTrue(page.contains("1") && page.contains("2")
                && page.contains("3"), page.toString());
        assertTrue(page.contains("6"), "grand total 1+2+3");
    }

    @Test
    void borderNoneAndHorizontalPresets() throws Exception {
        JasperDesign none = new JasperDesignCompiler().compile(definition(
                Map.of("repeatHeader", true,
                        "style", Map.of("borderPreset", "NONE"))));
        JRDesignBand header = (JRDesignBand) none.getPageHeader();
        JRDesignTextElement cell = (JRDesignTextElement)
                header.getElements()[0];
        assertEquals(0f, cell.getLineBox().getTopPen().getLineWidth());
        assertEquals(0f, cell.getLineBox().getBottomPen().getLineWidth());

        JasperDesign horizontal = new JasperDesignCompiler().compile(
                definition(Map.of("repeatHeader", true,
                        "style", Map.of("borderPreset", "HORIZONTAL"))));
        JRDesignBand hHeader = (JRDesignBand) horizontal.getPageHeader();
        JRDesignTextElement hCell = (JRDesignTextElement)
                hHeader.getElements()[0];
        assertTrue(hCell.getLineBox().getBottomPen().getLineWidth() > 0);
        assertEquals(0f, hCell.getLineBox().getLeftPen().getLineWidth());
    }

    @Test
    void pageNumberCurrentTotalAcrossPages() throws Exception {
        JasperPrint print = new JasperReportRenderer().fill(
                definition(Map.of("repeatHeader", true)), rows(200),
                Map.of());
        int pages = print.getPages().size();
        assertTrue(pages > 1);
        List<String> first = texts(print, 0);
        assertTrue(first.stream().anyMatch(t -> t.startsWith("Trang 1")),
                first.toString());
        assertTrue(first.contains(String.valueOf(pages)),
                "total pages on first page: " + first);
        List<String> last = texts(print, pages - 1);
        assertTrue(last.stream().anyMatch(
                t -> t.startsWith("Trang " + pages)), last.toString());
    }

    @Test
    void validatorRejectsBogusStyle() {
        Map<String, Object> def = definition(Map.of(
                "repeatHeader", true,
                "style", Map.of("borderPreset", "SPARKLE",
                        "headerBackgroundColor", "red",
                        "footerSpacingMm", 99),
                "rowNumber", Map.of("enabled", true, "scope", "PAGE")));
        assertFalse(new ReportDefinitionValidator().validate(def).isEmpty());
    }
}
