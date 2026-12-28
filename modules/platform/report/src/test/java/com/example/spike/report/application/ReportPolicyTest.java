package com.example.spike.report.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportContentHash;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportParameterPolicy;

/** Policy units: hash, parameters, ACL, formula injection. */
class ReportPolicyTest {

    @Test
    void contentHashIgnoresKeyOrderNumericSpellingAndItself() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("key", "hoa-don");
        a.put("maxRows", 100);
        a.put("nested", Map.of("x", 1, "y", "z"));
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("nested", Map.of("y", "z", "x", 1.0));
        b.put("maxRows", 100.0);
        b.put("key", "hoa-don");
        b.put("contentHash", ReportContentHash.of(a));
        assertEquals(ReportContentHash.of(a),
                ReportContentHash.of(b));
        assertTrue(ReportContentHash.of(a)
                .matches("sha256:[0-9a-f]{64}"));
        b.put("key", "khac");
        assertFalse(ReportContentHash.of(a)
                .equals(ReportContentHash.of(b)));
    }

    private static Map<String, Object> definitionWithParams() {
        return Map.of("parameters", List.of(
                Map.of("key", "status", "label", "Trạng thái",
                        "type", "ENUM", "required", true,
                        "options", List.of(
                                Map.of("value", "APPROVED",
                                        "label", "Đã duyệt"),
                                Map.of("value", "DRAFT",
                                        "label", "Nháp")),
                        "filter", Map.of("field", "status",
                                "op", "EQ")),
                Map.of("key", "minAmount", "label", "Tối thiểu",
                        "type", "NUMBER", "required", false,
                        "sensitive", true,
                        "filter", Map.of("field", "amount",
                                "op", "GTE"))));
    }

    @Test
    void parameterBindsFilterAndMasksAudit() {
        var bound = ReportParameterPolicy.bind(
                definitionWithParams(),
                Map.of("status", "APPROVED",
                        "minAmount", "5000"));
        assertEquals(2, bound.filters().size());
        assertEquals("status", bound.filters().get(0).field());
        assertEquals("APPROVED", bound.filters().get(0).value());
        assertEquals("5000", bound.filters().get(1).value());
        assertFalse(bound.maskedForAudit().contains("APPROVED"));
        assertFalse(bound.maskedForAudit().contains("5000"));
        assertTrue(bound.maskedForAudit()
                .contains("minAmount=***"));
        assertTrue(bound.maskedForAudit()
                .contains("status=sha256:"));
    }

    @Test
    void parameterSmugglingRefused() {
        Map<String, Object> def = definitionWithParams();
        // System parameter override attempt.
        assertThrows(
                ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(def, Map.of(
                        "status", "APPROVED",
                        "REPORT_LOCALE", "en_US")));
        // Identity smuggle.
        assertThrows(
                ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(def, Map.of(
                        "status", "APPROVED",
                        "tenantId", "tenant-b")));
        // Enum outside options.
        assertThrows(
                ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(def,
                        Map.of("status", "SECRET")));
        // Missing required.
        assertThrows(
                ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(def, Map.of()));
        // Non-scalar value.
        assertThrows(
                ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(def, Map.of(
                        "status", List.of("APPROVED"))));
        // Declaring a reserved parameter is itself invalid.
        assertThrows(
                ReportParameterPolicy.InvalidParameter.class,
                () -> ReportParameterPolicy.bind(
                        Map.of("parameters", List.of(Map.of(
                                "key", "REPORT_DATA_SOURCE",
                                "label", "x", "type", "STRING",
                                "required", false))),
                        Map.of()));
    }

    @Test
    void aclDenyWinsAndNoAclIsNeutral() {
        var entries = List.of(
                new ReportAclPolicy.Entry("group", "ke-toan",
                        "export", "allow"),
                new ReportAclPolicy.Entry("user", "user-a",
                        "export", "deny"));
        assertEquals(ReportAclPolicy.Decision.DENIED,
                ReportAclPolicy.evaluate(entries, "user-a",
                        Set.of("ke-toan", "admin"), "export"));
        assertEquals(ReportAclPolicy.Decision.ALLOWED,
                ReportAclPolicy.evaluate(entries, "user-b",
                        Set.of("ke-toan"), "export"));
        // ACL exists but no allow for this action/user.
        assertEquals(ReportAclPolicy.Decision.DENIED,
                ReportAclPolicy.evaluate(entries, "user-c",
                        Set.of(), "export"));
        // QA28-F-1 own-decision 2026-12-28: admin group alone
        // never grants export/print; explicit allow required.
        assertEquals(ReportAclPolicy.Decision.DENIED,
                ReportAclPolicy.evaluate(entries, "root",
                        Set.of("admin"), "export"));
        assertEquals(ReportAclPolicy.Decision.DENIED,
                ReportAclPolicy.evaluate(entries, "root",
                        Set.of("admin"), "print"));
        // Admin still views/designs/publishes (not locked out).
        assertEquals(ReportAclPolicy.Decision.ALLOWED,
                ReportAclPolicy.evaluate(entries, "root",
                        Set.of("admin"), "view"));
        // Explicit allow for the admin group exports; revoking
        // it (entry removed) denies on the next evaluation.
        var withAdminAllow = List.of(
                new ReportAclPolicy.Entry("group", "admin",
                        "export", "allow"));
        assertEquals(ReportAclPolicy.Decision.ALLOWED,
                ReportAclPolicy.evaluate(withAdminAllow, "root",
                        Set.of("admin"), "export"));
        assertEquals(ReportAclPolicy.Decision.NO_ACL,
                ReportAclPolicy.evaluate(List.of(), "user-a",
                        Set.of(), "export"));
    }

    @Test
    void formulaInjectionNeutralised() {
        assertEquals("'=1+1",
                JasperReportRenderer.sanitizeCell("=1+1"));
        assertEquals("'\t=1+1",
                JasperReportRenderer.sanitizeCell("\t=1+1"));
        assertEquals("' @SUM(A1:A9)",
                JasperReportRenderer.sanitizeCell(" @SUM(A1:A9)"));
        assertEquals("'＝1+1",
                JasperReportRenderer.sanitizeCell("＝1+1"));
        assertEquals("'-50x",
                JasperReportRenderer.sanitizeCell("-50x"));
        assertEquals("'|calc",
                JasperReportRenderer.sanitizeCell("|calc"));
        assertEquals("'%1+1",
                JasperReportRenderer.sanitizeCell("%1+1"));
        assertEquals("'\r\n=1+1",
                JasperReportRenderer.sanitizeCell("\r\n=1+1"));
        assertEquals("'\u0000=1+1",
                JasperReportRenderer.sanitizeCell("\u0000=1+1"));
        assertEquals("'\uFEFF=1+1",
                JasperReportRenderer.sanitizeCell("\uFEFF=1+1"));
        assertEquals("'\u00A0@SUM(1)",
                JasperReportRenderer.sanitizeCell("\u00A0@SUM(1)"));
        assertEquals("'｜calc",
                JasperReportRenderer.sanitizeCell("｜calc"));
        assertEquals("'％1+1",
                JasperReportRenderer.sanitizeCell("％1+1"));
        // Plain numbers and ordinary text untouched.
        assertEquals("-50",
                JasperReportRenderer.sanitizeCell("-50"));
        assertEquals("+50",
                JasperReportRenderer.sanitizeCell("+50"));
        assertEquals("Công ty A",
                JasperReportRenderer.sanitizeCell("Công ty A"));
    }

    @Test
    void validatorRejectsReservedParameterAndBadFilter() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "hoa-don");
        def.put("name", "Hoá đơn");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of(
                        "top", Map.of("value", 12, "unit", "mm"),
                        "right", Map.of("value", 12, "unit", "mm"),
                        "bottom", Map.of("value", 12, "unit", "mm"),
                        "left", Map.of("value", 12, "unit", "mm"))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "invoice",
                "fields", List.of(Map.of("key", "customer",
                        "label", "Khách", "type", "STRING"))));
        def.put("parameters", List.of(
                Map.of("key", "tenantId", "label", "x",
                        "type", "STRING", "required", false),
                Map.of("key", "status", "label", "y",
                        "type", "STRING", "required", false,
                        "filter", Map.of("field", "salary",
                                "op", "EQ"))));
        def.put("bands", List.of(Map.of(
                "key", "detail", "type", "DETAIL",
                "height", Map.of("value", 8, "unit", "mm"),
                "elements", List.of())));
        var codes = new ReportDefinitionValidator().validate(def)
                .stream().map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_PARAMETER_RESERVED"),
                codes.toString());
        assertTrue(codes.contains("REPORT_PARAMETER_FILTER"),
                codes.toString());
    }
}
