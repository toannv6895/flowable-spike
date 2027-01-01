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

    /** FG2 case 10/14 seeded: footerLabel "Cong" with no
     *  colSpan auto-spanned into the first column group and
     *  the native export refused a valid definition. The
     *  auto-span now shrinks to the group boundary. */
    /** Seeded regression (BASE fix-all): a money-first table
     *  with no authored footerLabel printed the default grand
     *  label over the first column and silently dropped its
     *  total. First column total now yields span 0. */
    @Test
    void firstColumnTotalYieldsNoLabelCell() {
        var leaves = List.of(leaf("tien"), leaf("luong"));
        Map<String, Map<String, Object>> byKey = Map.of(
                "tien", Map.of("key", "tien",
                        "footerExpression",
                        Map.of("kind", "VARIABLE")),
                "luong", Map.of("key", "luong",
                        "footerExpression",
                        Map.of("kind", "FUNCTION")));
        assertEquals(0, JasperDesignCompiler.footerLabelSpan(
                leaves, byKey, null, "footerExpression"));
        assertEquals(0, JasperDesignCompiler.footerLabelSpan(
                leaves, byKey, Map.of("text", "Cộng"),
                "footerExpression"));
    }

    @Test
    void autoSpanClampsToColumnGroupBoundary() {
        var leaves = List.of(leaf("c01"), leaf("c02"),
                leaf("c03"), leaf("c04"), leaf("c05"),
                leaf("c06"));
        Map<String, Map<String, Object>> byKey = Map.of(
                "c01", Map.of("key", "c01"),
                "c02", Map.of("key", "c02"),
                "c03", Map.of("key", "c03"),
                "c04", Map.of("key", "c04"),
                "c05", Map.of("key", "c05"),
                "c06", Map.of("key", "c06",
                        "footerExpression",
                        Map.of("kind", "FUNCTION")));
        var groups = List.of(Map.of("key", "g1",
                "label", "Luong san pham",
                "children", List.of("c05", "c06")));
        // Raw auto-span 5 cuts group [4,6): clamped to 4.
        assertEquals(4, JasperDesignCompiler.footerLabelSpan(
                leaves, byKey, Map.of("text", "Cộng"),
                "footerExpression", groups));
        // Authored colSpan stays exact (validator refuses).
        assertEquals(5, JasperDesignCompiler.footerLabelSpan(
                leaves, byKey,
                Map.of("text", "Cộng", "colSpan", 5),
                "footerExpression", groups));
        org.junit.jupiter.api.Assertions.assertTrue(
                JasperDesignCompiler.footerLabelCutsColumnGroup(
                        5, leaves, groups));
        org.junit.jupiter.api.Assertions.assertFalse(
                JasperDesignCompiler.footerLabelCutsColumnGroup(
                        4, leaves, groups));
        // Group starting at the first leaf: no boundary
        // before the first total, span 0 (validator error).
        var headLeaves = List.of(leaf("sl"), leaf("tt"));
        Map<String, Map<String, Object>> headByKey = Map.of(
                "sl", Map.of("key", "sl"),
                "tt", Map.of("key", "tt",
                        "footerExpression",
                        Map.of("kind", "FUNCTION")));
        var headGroups = List.of(Map.of("key", "g0",
                "label", "Theo so",
                "children", List.of("sl", "tt")));
        assertEquals(0, JasperDesignCompiler.footerLabelSpan(
                headLeaves, headByKey, Map.of("text", "Cộng"),
                "footerExpression", headGroups));
    }

    @Test
    void authoredColSpanExactAndAbsentLabelZero() {
        assertEquals(1, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY,
                Map.of("text", "Cộng", "colSpan", 1),
                "footerExpression"));
        // Absent grand label defaults (FG5-F C2/FG3);
        // absent group label and blank text stay 0.
        assertEquals(3, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY, null, "footerExpression"));
        assertEquals(0, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY, null,
                "groupFooterExpression"));
        assertEquals(0, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY, Map.of("text", "  "),
                "footerExpression"));
        assertEquals("TỔNG CỘNG",
                JasperDesignCompiler.defaultGrandTotalLabel(
                        Map.of("locale", "vi-VN")));
        assertEquals("Grand total",
                JasperDesignCompiler.defaultGrandTotalLabel(
                        Map.of("locale", "en-US")));
        assertEquals(4, JasperDesignCompiler.footerLabelSpan(
                LEAVES, BY_KEY, Map.of("text", "Cộng"),
                "groupFooterExpression"));
    }
}
