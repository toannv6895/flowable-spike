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
import net.sf.jasperreports.engine.design.JRDesignTextElement;
import net.sf.jasperreports.engine.design.JRDesignTextField;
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

/** F-minor cluster A: C2 horizontal grid + centred page
 * footer, C3 STT header inherits unanimous column header
 * style, C7 header italic + cell bold/italic/line-spacing. */
class ReportFminorATest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> column(String key,
            Map<String, Object> headerCell,
            Map<String, Object> cell) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("key", key);
        c.put("label", "HDR" + key.toUpperCase());
        c.put("width", mm(90));
        c.put("expression", fld(key));
        if (headerCell != null) c.put("headerCell", headerCell);
        if (cell != null) c.put("cell", cell);
        return c;
    }

    private static Map<String, Object> definition(
            Map<String, Object> style, String engine,
            List<Map<String, Object>> columns, boolean stt) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("key", "fminor-a");
        d.put("name", "Fminor A");
        d.put("locale", "vi-VN");
        d.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(15), "right", mm(15),
                        "bottom", mm(15), "left", mm(15))));
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "code", "label", "Mã",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "MONEY"))));
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("repeatHeader", true);
        props.put("engine", engine);
        props.put("style", style);
        props.put("columns", columns);
        if (stt) {
            props.put("rowNumber", Map.of("enabled", true,
                    "scope", "REPORT", "label", "STT",
                    "widthMm", 10));
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(180));
        table.put("height", mm(6));
        table.put("table", props);
        Map<String, Object> pageNumber = new LinkedHashMap<>();
        pageNumber.put("key", "pn");
        pageNumber.put("type", "PAGE_NUMBER");
        pageNumber.put("x", mm(72));
        pageNumber.put("y", mm(0));
        pageNumber.put("width", mm(36));
        pageNumber.put("height", mm(6));
        pageNumber.put("pageNumber",
                Map.of("mode", "CURRENT_TOTAL"));
        pageNumber.put("styleKey", "el_pn");
        d.put("styles", List.of(Map.of("key", "el_pn",
                "fontSizePt", 9, "align", "CENTER")));
        d.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(6),
                        "elements", List.of(table)),
                Map.of("key", "pf", "type", "PAGE_FOOTER",
                        "height", mm(8),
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

    private static JRDesignBand detailBand(JasperDesign design) {
        return (JRDesignBand) ((JRDesignSection)
                design.getDetailSection()).getBandsList().get(0);
    }

    @Test
    void horizontalPresetOwnsTopEdgeEveryDetailRow()
            throws Exception {
        Map<String, Object> def = definition(
                Map.of("borderPreset", "HORIZONTAL",
                        "zebra", true,
                        "borderColor", "#bfbfbf"),
                "FLATTEN",
                List.of(column("code", null, null),
                        column("amount", null, null)),
                false);
        JasperDesign design = new JasperDesignCompiler()
                .compile(def);
        for (JRElement e : detailBand(design).getElements()) {
            JRDesignTextElement cell = (JRDesignTextElement) e;
            assertTrue(cell.getLineBox().getTopPen()
                    .getLineWidth() > 0, "top pen");
            assertTrue(cell.getLineBox().getBottomPen()
                    .getLineWidth() > 0, "bottom pen");
            assertEquals(0f, cell.getLineBox().getLeftPen()
                    .getLineWidth(), "no verticals");
        }
    }

    @Test
    void gridPresetOwnsLeftEdgeEveryCell() throws Exception {
        Map<String, Object> def = definition(
                Map.of("borderPreset", "GRID"), "FLATTEN",
                List.of(column("code", null, null),
                        column("amount", null, null)),
                false);
        JasperDesign design = new JasperDesignCompiler()
                .compile(def);
        for (JRElement e : detailBand(design).getElements()) {
            JRDesignTextElement cell = (JRDesignTextElement) e;
            assertTrue(cell.getLineBox().getLeftPen()
                    .getLineWidth() > 0, "left pen");
            assertTrue(cell.getLineBox().getTopPen()
                    .getLineWidth() > 0, "top pen");
        }
    }

    @Test
    void sttHeaderInheritsUnanimousColumnHeaderStyle()
            throws Exception {
        Map<String, Object> header = Map.of(
                "backgroundColor", "#0b5394",
                "color", "#ffffff", "fontSizePt", 9);
        for (String engine : List.of("FLATTEN", "NATIVE")) {
            Map<String, Object> def = definition(
                    Map.of("borderPreset", "GRID"), engine,
                    List.of(column("code", header, null),
                            column("amount", header, null)),
                    true);
            JasperPrint print = new JasperReportRenderer()
                    .fill(def, rows(2), Map.of());
            List<JRPrintText> texts = new ArrayList<>();
            collect(print.getPages().get(0).getElements(), texts);
            JRPrintText stt = texts.stream()
                    .filter(t -> "STT".equals(t.getFullText()))
                    .findFirst().orElseThrow();
            assertEquals(Color.decode("#0b5394"),
                    stt.getBackcolor(), engine + " STT bg");
            assertEquals(Color.WHITE, stt.getForecolor(),
                    engine + " STT fg");
        }
    }

    private static void collect(List<JRPrintElement> elements,
            List<JRPrintText> out) {
        for (JRPrintElement e : elements) {
            if (e instanceof JRPrintText t) {
                out.add(t);
            } else if (e instanceof JRPrintFrame f) {
                collect(f.getElements(), out);
            }
        }
    }

    @Test
    void headerItalicAndCellBoldItalicLineSpacing()
            throws Exception {
        Map<String, Object> def = definition(
                Map.of("borderPreset", "GRID",
                        "headerItalic", true),
                "FLATTEN",
                List.of(column("code", null,
                                Map.of("bold", true,
                                        "italic", true,
                                        "lineSpacing", 1.6)),
                        column("amount", null, null)),
                false);
        assertTrue(new ReportDefinitionValidator()
                .validate(def).isEmpty(),
                () -> new ReportDefinitionValidator()
                        .validate(def).toString());
        JasperDesign design = new JasperDesignCompiler()
                .compile(def);
        JRDesignBand header = (JRDesignBand)
                design.getPageHeader();
        assertTrue(((JRDesignTextElement)
                header.getElements()[0]).isItalic(),
                "header italic");
        JRDesignTextElement detail = (JRDesignTextElement)
                detailBand(design).getElements()[0];
        assertTrue(detail.isBold(), "cell bold");
        assertTrue(detail.isItalic(), "cell italic");
        assertEquals(1.6f, detail.getParagraph()
                .getLineSpacingSize(), 0.01f);
    }

    @Test
    void validatorRejectsBogusItalicAndLineSpacing() {
        Map<String, Object> def = definition(
                Map.of("headerItalic", "yes"), "FLATTEN",
                List.of(column("code", null,
                                Map.of("italic", "yes",
                                        "lineSpacing", 5)),
                        column("amount", null, null)),
                false);
        assertFalse(new ReportDefinitionValidator()
                .validate(def).isEmpty());
    }

    @Test
    void centredPageNumberJunctionCentresText()
            throws Exception {
        Map<String, Object> def = definition(
                Map.of("borderPreset", "GRID"), "FLATTEN",
                List.of(column("code", null, null),
                        column("amount", null, null)),
                false);
        JasperDesign design = new JasperDesignCompiler()
                .compile(def);
        JRDesignBand footer = (JRDesignBand)
                design.getPageFooter();
        JRDesignTextField prefix = null;
        for (JRElement e : footer.getElements()) {
            if (e instanceof JRDesignTextField t
                    && t.getExpression() != null
                    && t.getExpression().getText()
                            .contains("Trang")) {
                prefix = t;
            }
        }
        assertTrue(prefix != null, "page number prefix field");
        int boxX = (int) Math.round(72 * 72.0 / 25.4);
        int boxW = (int) Math.round(36 * 72.0 / 25.4);
        int junction = prefix.getX() + prefix.getWidth() - boxX;
        // Old fixed 60/40 split: junction 61pt of 102pt box,
        // text centre ~5pt left of box centre. Centred text
        // needs the junction right of centre (prefix wider
        // than the total), roughly 65-73pt at 9pt.
        assertTrue(junction > boxW * 3 / 5
                && junction < boxW * 3 / 4,
                "junction " + junction + " of " + boxW);
    }
}
