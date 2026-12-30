package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.JasperExpressionCompiler;
import com.example.spike.report.domain.ReportExpressionEvaluator;
import com.example.spike.report.domain.ReportFlowLayout;

/** Paired C1 minor + Pageless (dev G, 2026-12-30): FORMAT_DATE
 *  prints dd/MM/yyyy in the Jasper lowering (was toString() =
 *  ISO, so CONCAT("Ngay: ", FORMAT_DATE(ngay)) printed
 *  "Ngay: 2026-12-28" in PDF while preview showed 28/12/2026),
 *  and a separator LINE maps through the flow transform instead
 *  of staying at authored y over the reflowed note. */
class ReportFg2DevGTest {

    private static Map<String, Object> expr(String kind,
            Object... kv) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("kind", kind);
        for (int i = 0; i < kv.length; i += 2) {
            e.put((String) kv[i], kv[i + 1]);
        }
        return e;
    }

    private static Map<String, Object> ngayPrefix() {
        return expr("FUNCTION", "function", "CONCAT", "args", List.of(
                expr("LITERAL", "value", "Ngày: "),
                expr("FUNCTION", "function", "FORMAT_DATE", "args",
                        List.of(expr("FIELD", "ref", "ngay")))));
    }

    @Test
    void formatDateCompilesToDdMmYyyyNotIsoToString() {
        String compiled = new JasperExpressionCompiler()
                .compile(ngayPrefix());
        assertTrue(compiled.contains("formatDateTime"),
                compiled);
        assertTrue(compiled.contains("dd/MM/yyyy"), compiled);
        assertFalse(compiled.contains("toString()"), compiled);
    }

    @Test
    void evaluatorFormatsIsoStringAndLocalDate() {
        ReportExpressionEvaluator evaluator =
                new ReportExpressionEvaluator();
        assertEquals("Ngày: 28/12/2026", evaluator.evaluate(
                ngayPrefix(), ReportExpressionEvaluator.Context.of(
                        Map.of("ngay", "2026-12-28"))));
        assertEquals("Ngày: 28/12/2026", evaluator.evaluate(
                ngayPrefix(), ReportExpressionEvaluator.Context.of(
                        Map.of("ngay", LocalDate.of(2026, 12, 28)))));
    }

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(x));
        e.put("y", mm(y));
        e.put("width", mm(w));
        e.put("height", mm(h));
        return e;
    }

    @Test
    void separatorLineMapsBetweenMoneyRowAndNote() {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", "detail");
        band.put("type", "DETAIL");
        band.put("height", mm(60));
        band.put("elements", List.of(
                el("name", "FIELD", 0, 0, 90, 7),
                el("date", "FIELD", 90, 0, 90, 7),
                el("money", "FIELD", 0, 12, 90, 8),
                el("rate", "FIELD", 90, 12, 90, 8),
                el("line", "LINE", 0, 28, 180, 1),
                el("note", "TEXT", 0, 34, 180, 14)));
        ReportFlowLayout.BandFlow flow =
                ReportFlowLayout.bandFlow(band);
        assertEquals(12.0, flow.yByElementKey().get("money"), 0.01);
        // Gap clamp 6mm reflows the note 34 -> 26.
        assertEquals(26.0, flow.yByElementKey().get("note"), 0.01);
        double lineY = flow.yByElementKey().get("line");
        // Was 28: through the note text. Mapped into the gap.
        assertTrue(lineY > 20 && lineY < 26, "lineY=" + lineY);
        assertEquals(23.43, lineY, 0.05);
    }
}
