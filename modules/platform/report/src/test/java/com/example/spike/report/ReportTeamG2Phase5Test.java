package com.example.spike.report;

import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportColumnLayout;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * G2 PATCH-SPEC P2 (phase5 local): footer label with no
 * authored colSpan auto-spans the leading non-total columns
 * instead of trapping "Cong" in the narrow STT column (or
 * dropping the label entirely on the band path); authored
 * colSpan stays exact. Mirror of FE footerLabelSpan.
 * Not compiled locally (no Java toolchain) — text-level
 * seeded for the first mvn run.
 */
class ReportTeamG2Phase5Test {

    private static ReportColumnLayout.Leaf leaf(String key) {
        return new ReportColumnLayout.Leaf(
                key, 0, 20, true, 1, 0);
    }

    private static final List<ReportColumnLayout.Leaf> LEAVES =
            List.of(leaf("stt"), leaf("ten"), leaf("dvt"),
                    leaf("tien"));

    private static final Map<String, Map<String, Object>> BY_KEY =
            Map.of("stt", Map.of("key", "stt"),
                    "ten", Map.of("key", "ten"),
                    "dvt", Map.of("key", "dvt"),
                    "tien", Map.of("key", "tien",
                            "footerExpression",
                            Map.of("kind", "FUNCTION")));

    @Test
    void absentColSpanSpansToFirstTotalColumn() {
        assertEquals(3, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY, Map.of("text", "Cộng"),
                "footerExpression"));
        assertEquals(3, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY,
                Map.of("text", "Tổng cộng (Total):"),
                "footerExpression"));
    }

    @Test
    void authoredColSpanExactAndAbsentLabelZero() {
        assertEquals(1, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY,
                Map.of("text", "Cộng", "colSpan", 1),
                "footerExpression"));
        assertEquals(0, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY, null, "footerExpression"));
        assertEquals(4, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY, Map.of("text", "Cộng"),
                "groupFooterExpression"));
    }
}
