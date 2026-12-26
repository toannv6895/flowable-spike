package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDefinitionService;
import com.example.spike.report.domain.ReportAclPolicy;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportMath;

/**
 * Đội E Senior QA đối kháng 2026-12-26 (security/persona/large/
 * dynamic/export/Pageless/designer invariants) + mẫu người dùng
 * hoá đơn GTGT/P&L/phiếu thu-chi/giấy báo nợ (clean-room, không
 * copy logo/thương hiệu). FAIL đã chứng minh trên main e2a7424d:
 * AMOUNT_IN_WORDS bị validator từ chối (mọi mẫu chứng từ cần số
 * tiền bằng chữ), deny ACL có khoảng trắng thừa không khớp nên
 * allow thắng deny, page watermark 100k/bogus/orientation lạ qua
 * validator im lặng, ACL entries không trần.
 */
class ReportUigateE20261226Test {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> definition(String function) {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("key", "f");
        el.put("type", "FIELD");
        el.put("x", mm(0));
        el.put("y", mm(0));
        el.put("width", mm(186));
        el.put("height", mm(6));
        el.put("expression", function == null
                ? Map.of("kind", "FIELD", "ref", "region")
                : Map.of("kind", "FUNCTION", "function", function,
                        "args", List.of(Map.of("kind", "FIELD",
                                "ref", "amount"))));
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "hoa-don-e");
        def.put("name", "Hoá đơn");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation",
                "PORTRAIT", "margins", Map.of("top", mm(12),
                        "right", mm(12), "bottom", mm(12),
                        "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale", "maxRows", 1000, "fields",
                List.of(Map.of("key", "region", "label", "Vùng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tiền",
                                "type", "MONEY"))));
        def.put("bands", List.of(Map.of("key", "detail", "type",
                "DETAIL", "height", mm(6), "elements", List.of(el))));
        return def;
    }

    /** Oracle từ mẫu người dùng (số liệu mẫu, chữ đọc chuẩn). */
    @Test
    void amountInWordsMatchesInvoiceReceiptDebitNoteSamples() {
        assertEquals("Bốn triệu không trăm mười sáu nghìn hai trăm",
                ReportMath.amountInWords(new BigDecimal("4016200")));
        assertEquals("Ba triệu",
                ReportMath.amountInWords(new BigDecimal("3000000")));
        assertEquals("Năm mươi triệu",
                ReportMath.amountInWords(new BigDecimal("50000000")));
        assertEquals("Hai mươi bảy triệu năm trăm nghìn",
                ReportMath.amountInWords(new BigDecimal("27500000")));
        assertEquals("Một triệu hai trăm nghìn",
                ReportMath.amountInWords(new BigDecimal("1200000")));
        assertEquals("Không", ReportMath.amountInWords(0));
        assertEquals("Mười lăm", ReportMath.amountInWords(15));
        assertEquals("Hai mươi mốt", ReportMath.amountInWords(21));
        assertEquals("Một trăm lẻ một",
                ReportMath.amountInWords(101));
        assertEquals("Một nghìn không trăm lẻ năm",
                ReportMath.amountInWords(1005));
        assertEquals("Âm năm trăm nghìn",
                ReportMath.amountInWords(new BigDecimal("-500000")));
        assertEquals("Một phẩy năm",
                ReportMath.amountInWords(new BigDecimal("1.5")));
        assertNull(ReportMath.amountInWords(null));
        assertNull(ReportMath.amountInWords("không phải số"));
        assertNull(ReportMath.amountInWords(
                new BigDecimal("1E+30")));
        // Validator + render thật qua Jasper (không chỉ hàm thuần).
        var validator = new ReportDefinitionValidator();
        assertEquals(List.of(),
                validator.validate(definition("AMOUNT_IN_WORDS")));
    }

    @Test
    void amountInWordsRendersInPdfAndXlsxWithoutFormula() throws Exception {
        var renderer = new JasperReportRenderer();
        List<Map<String, Object>> rows = List.of(Map.of("region", "=HYPERLINK(\"x\")",
                "amount", new BigDecimal("4016200")));
        byte[] pdf = renderer.render(definition("AMOUNT_IN_WORDS"),
                rows, Map.of(), JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000);
        byte[] xlsx = renderer.render(definition(null), rows,
                Map.of(), JasperReportRenderer.Format.XLSX);
        String xml = unzip(xlsx);
        assertTrue(!xml.contains("<f>"), "no live Excel formula");
        assertTrue(xml.contains("&apos;=HYPERLINK"),
                "formula injection neutralised: " + xml);
    }

    @Test
    void paddedDenyStillWinsAndNewPaddedEntriesRefused() {
        var entries = List.of(
                new ReportAclPolicy.Entry("user", "user-a",
                        "export", "allow"),
                new ReportAclPolicy.Entry("user", " user-a ",
                        "export", "deny"));
        assertEquals(ReportAclPolicy.Decision.DENIED,
                ReportAclPolicy.evaluate(entries, "user-a",
                        Set.of(), "export"));
        assertThrows(IllegalArgumentException.class, () ->
                ReportAclPolicy.requireValid(
                        new ReportAclPolicy.Entry("user", " user-a",
                                "export", "deny")));
    }

    @Test
    void aclEntriesCappedAt500() {
        var service = new ReportDefinitionService(
                (com.example.spike.report.application
                        .ReportPolicyStore) null);
        List<ReportAclPolicy.Entry> many = new java.util.ArrayList<>();
        for (int i = 0; i < 501; i++) {
            many.add(new ReportAclPolicy.Entry("user", "u" + i,
                    "view", "allow"));
        }
        var refused = assertThrows(
                ReportDefinitionService.DefinitionRefused.class,
                () -> service.replaceAcl("tenant-a", "admin-a",
                        Set.of("admin"), "hoa-don-e", many));
        assertTrue(refused.getMessage().contains("500"));
    }

    @Test
    void pageShapeFailClosedWatermarkOrientationUnknownKey() {
        var validator = new ReportDefinitionValidator();
        Map<String, Object> def = definition(null);
        Map<String, Object> page = new LinkedHashMap<>(
                (Map<String, Object>) def.get("page"));
        page.put("watermark", "X".repeat(101));
        page.put("bogusKey", 1);
        page.put("orientation", "DIAGONAL");
        def.put("page", page);
        var codes = validator.validate(def).stream()
                .map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_PAGE_WATERMARK"), codes.toString());
        assertTrue(codes.contains("REPORT_PAGE_PROPS"), codes.toString());
        assertTrue(codes.contains("REPORT_PAGE_ORIENTATION"), codes.toString());
        // Watermark mẫu hợp lệ vẫn qua.
        page.put("watermark", "HOÁ ĐƠN MẪU");
        page.remove("bogusKey");
        page.put("orientation", "PORTRAIT");
        assertEquals(List.of(), validator.validate(def));
    }

    private static String unzip(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().contains("sheet")
                        || entry.getName().contains("sharedStrings")) {
                    out.append(new String(zip.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        return out.toString();
    }
}
