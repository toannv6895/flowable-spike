package com.example.spike.report;

import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.application.ReportDefinitionService;
import com.example.spike.report.application.ReportPolicyStore;
import com.example.spike.report.domain.ReportColumnLayout;
import com.example.spike.report.domain.ReportDefinitionValidator;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** RETEST2-F blockers: draft survives overlap/overflow layout
 *  errors, publish stays strict, touching edges are not overlap. */
class ReportFg2DevBlockersTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> text(String key, double x,
            double y, double w) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", "TEXT");
        e.put("text", key);
        e.put("x", mm(x));
        e.put("y", mm(y));
        e.put("width", mm(w));
        e.put("height", mm(8));
        return e;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> defWithTitle(
            List<Map<String, Object>> elements, double margin) {
        Map<String, Object> def = new LinkedHashMap<>(
                ReportTestSupport.definition());
        Map<String, Object> page = new LinkedHashMap<>(
                (Map<String, Object>) def.get("page"));
        page.put("margins", Map.of("top", mm(margin), "right",
                mm(margin), "bottom", mm(margin), "left", mm(margin)));
        def.put("page", page);
        List<Map<String, Object>> bands = new ArrayList<>();
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            Map<String, Object> copy = new LinkedHashMap<>(band);
            if ("TITLE".equals(band.get("type"))) {
                copy.put("height", mm(30));
                copy.put("elements", elements);
            }
            bands.add(copy);
        }
        def.put("bands", bands);
        def.put("layout", Map.of("version", 2, "mode", "FLOW"));
        return def;
    }

    private static ReportPolicyStore store(
            AtomicReference<ReportPolicyStore.StoredDefinition> saved) {
        return new ReportPolicyStore() {
            @Override public Optional<StoredDefinition> findDraft(
                    String t, String k) {
                return Optional.ofNullable(saved.get());
            }
            @Override public Optional<StoredDefinition>
                    findPublished(String t, String k) {
                return Optional.empty();
            }
            @Override public List<StoredDefinition> findVersions(
                    String t, String k) { return List.of(); }
            @Override public int maxVersion(String t, String k) {
                return 0;
            }
            @Override public StoredDefinition upsertDraft(
                    StoredDefinition d, String actor, Instant now) {
                saved.set(d);
                return d;
            }
            @Override public boolean markPublished(
                    StoredDefinition d, String actor, Instant now) {
                return true;
            }
            @Override public List<ReportAclPolicy.Entry> aclEntries(
                    String t, String k) { return List.of(); }
            @Override public void replaceAcl(String t, String k,
                    List<ReportAclPolicy.Entry> entries,
                    String actor, Instant now) { }
        };
    }

    @Test
    void touchingEdgesAreNotOverlapOrOverflow() {
        // C1 spec: money x0 w90 + rate x90 w90, margins 15,
        // printable 180. Edges touch, nothing overlaps.
        var def = defWithTitle(List.of(
                text("money", 0, 12, 90), text("rate", 90, 12, 90)), 15);
        var codes = new ReportDefinitionValidator().validate(def)
                .stream().map(e -> e.code()).toList();
        assertFalse(codes.contains("REPORT_ELEMENT_OVERLAP"), codes.toString());
        assertFalse(codes.contains("REPORT_ELEMENT_OVERFLOW"), codes.toString());
    }

    @Test
    void draftSavesWithOverlapOverflowPublishStaysStrict() {
        var def = defWithTitle(List.of(
                text("a", 0, 0, 120), text("b", 60, 0, 140)), 15);
        var codes = new ReportDefinitionValidator().validate(def)
                .stream().map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_ELEMENT_OVERLAP"), codes.toString());
        assertTrue(codes.contains("REPORT_ELEMENT_OVERFLOW"), codes.toString());

        var saved = new AtomicReference<
                ReportPolicyStore.StoredDefinition>();
        var service = new ReportDefinitionService(store(saved));
        Set<String> designer = Set.of("access-modeling-write", "admin");
        var draft = service.saveDraft("tenant-a", "user-a",
                designer, def);
        assertEquals("draft", draft.status());
        assertThrows(
                ReportDefinitionService.DefinitionRefused.class,
                () -> service.publish("tenant-a", "user-a",
                        designer, "hoa-don"));
    }

    @Test
    void case02SummaryOverlapDraftReloadsPublishStrict() {
        // G2 case02 spec geometry: signature y32 h5 overlaps
        // note y36 in SUMMARY; the whole SUMMARY used to vanish
        // on reload because the draft save was refused.
        Map<String, Object> def = new LinkedHashMap<>(
                ReportTestSupport.definition());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("key", "summary");
        summary.put("type", "SUMMARY");
        summary.put("height", mm(42));
        summary.put("elements", List.of(
                text("amountWords", 0, 18, 180),
                text("buyer", 0, 26, 90),
                text("seller", 90, 26, 90),
                text("signature", 90, 32, 90),
                text("note", 90, 36, 90)));
        bands.add(summary);
        def.put("bands", bands);
        def.put("layout", Map.of("version", 2, "mode", "FLOW"));
        var codes = new ReportDefinitionValidator().validate(def)
                .stream().map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_ELEMENT_OVERLAP"),
                codes.toString());
        var saved = new AtomicReference<
                ReportPolicyStore.StoredDefinition>();
        var service = new ReportDefinitionService(store(saved));
        Set<String> designer = Set.of("access-modeling-write", "admin");
        service.saveDraft("tenant-a", "user-a", designer, def);
        // Reload: stored draft still carries all SUMMARY elements.
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> storedBands =
                (List<Map<String, Object>>) saved.get().definition()
                        .get("bands");
        var storedSummary = storedBands.stream()
                .filter(b -> "SUMMARY".equals(b.get("type")))
                .findFirst().orElseThrow();
        assertEquals(5, ((List<?>) storedSummary.get("elements"))
                .size());
        assertThrows(
                ReportDefinitionService.DefinitionRefused.class,
                () -> service.publish("tenant-a", "user-a",
                        designer, "hoa-don"));
    }

    private static ReportColumnLayout.Column col(String key,
            double authored, double content, double floor,
            int priority) {
        return new ReportColumnLayout.Column(key, key, 0, authored,
                false, 0, true, true, true, false, 0, false,
                content, floor, priority);
    }

    @Test
    void authoredWidthsThatFitStandExactly() {
        var result = ReportColumnLayout.solve(180, 267, List.of(
                col("vung", 45, 30, 20, 2),
                col("ten", 75, 95, 28, 2),
                col("tien", 60, 36, 36, 0)),
                List.of(),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR, 0.01);
        assertEquals(45, result.leaf("vung").widthMm(), 0.05);
        assertEquals(75, result.leaf("ten").widthMm(), 0.05);
        assertEquals(60, result.leaf("tien").widthMm(), 0.05);
        assertFalse(result.diagnostics().stream().anyMatch(d ->
                d.code().equals("WIDTH_REDISTRIBUTED")));
    }

    @Test
    void underfundedMoneyRedistributesWithWarning() {
        var result = ReportColumnLayout.solve(180, 267, List.of(
                col("ten", 162, 60, 28, 2),
                col("tien", 18, 36, 36, 0)),
                List.of(),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR, 0.01);
        assertTrue(result.leaf("tien").widthMm() > 18,
                result.leaves().toString());
        assertTrue(result.diagnostics().stream().anyMatch(d ->
                d.code().equals("WIDTH_REDISTRIBUTED")
                        && !d.error()));
    }

    @Test
    void authoredTotalBelowUsableStaysLeftoverWithWarning() {
        // RETEST3 C2 mirror: panel-typed 40/70/50 in 180 usable,
        // flex weights present — no silent fill, money shrink to
        // 50 stands, leftover is a warning not a redistribution.
        java.util.function.Function<ReportColumnLayout.Column,
                ReportColumnLayout.Column> flex =
                c -> new ReportColumnLayout.Column(c.key(), c.label(),
                        c.minMm(), c.preferredMm(), false, 1, true,
                        true, true, false, 0, false, c.contentMm(),
                        c.contentFloorMm(), c.shrinkPriority());
        var result = ReportColumnLayout.solve(180, 267, List.of(
                flex.apply(col("phong", 40, 30, 20, 2)),
                flex.apply(col("nhan", 70, 95, 28, 2)),
                flex.apply(col("luong", 50, 36, 36, 0))),
                List.of(),
                ReportColumnLayout.OverflowPolicy.DESIGN_ERROR, 0.01,
                ReportColumnLayout.DEFAULT_CELL_PADDING_MM, true);
        assertEquals(40, result.leaf("phong").widthMm(), 0.05);
        assertEquals(70, result.leaf("nhan").widthMm(), 0.05);
        assertEquals(50, result.leaf("luong").widthMm(), 0.05);
        assertTrue(result.diagnostics().stream().anyMatch(d ->
                d.code().equals("WIDTH_LEFTOVER") && !d.error()),
                result.diagnostics().toString());
    }
}
