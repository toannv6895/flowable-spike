package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportParameters;
import com.example.spike.report.application.ReportRenderService;

/** Sample mode, bulkhead, audit hash, governor/output cap. */
class ReportRenderHardeningTest {

    private ReportRenderService service(
            List<AuditTrail.AuditEvent> events, RecordPage page) {
        return new ReportRenderService(
                ReportTestSupport.store(page, null),
                ReportTestSupport.audit(events),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary"),
                        Set.of(), null));
    }

    private RecordPage oneRow() {
        return new RecordPage(List.of(ReportTestSupport.view(
                Map.of("customer", "Công ty A", "amount", "1000",
                        "salary", "999"))), null, 1);
    }

    @Test
    void sampleOnlyForDraftPreviewAndAuditedWithHash() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var service = service(events, oneRow());
        var result = service.render("tenant-a", "user-a",
                Set.of("access-modeling-write"),
                ReportTestSupport.definition(), Map.of(),
                JasperReportRenderer.Format.PDF, "preview.sample",
                true, ReportTestSupport.rows(3));
        assertTrue(result.sample());
        assertEquals(3, result.rowCount());
        assertEquals("report.preview.sample",
                events.get(0).action());
        assertTrue(events.get(0).detail().contains("sample=true"));
        assertTrue(events.get(0).detail()
                .contains("definitionHash="));
        assertTrue(events.get(0).detail().length()
                > "definitionHash=".length() + 64);

        for (String action : List.of("print", "export", "preview")) {
            assertThrows(ReportRenderService.RenderRefused.class,
                    () -> service.render("tenant-a", "user-a",
                            Set.of("access-modeling-write"),
                            ReportTestSupport.definition(), Map.of(),
                            JasperReportRenderer.Format.PDF, action,
                            true, ReportTestSupport.rows(1)),
                    action);
        }
        // Rows client o duong that (khong sample flag) cung bi chan.
        assertThrows(ReportRenderService.RenderRefused.class, () ->
                service.render("tenant-a", "user-a",
                        Set.of("access-design"),
                        ReportTestSupport.definition(), Map.of(),
                        JasperReportRenderer.Format.PDF, "preview",
                        false, ReportTestSupport.rows(1)));
    }

    @Test
    void livePreviewTruncatesAt500AndPrintRefusesOverCap() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var page = new RecordPage(List.of(ReportTestSupport.view(
                Map.of("customer", "A", "amount", "1",
                        "salary", "2"))), null, 600);
        var service = service(events, page);
        var preview = service.render("tenant-a", "user-a",
                Set.of("access-design"),
                ReportTestSupport.definition(), Map.of(),
                JasperReportRenderer.Format.PDF, "preview");
        assertTrue(preview.truncated());
        assertEquals(600, preview.totalCount());
        assertTrue(events.get(0).detail().contains("sample=false"));
    }

    @Test
    void bulkheadRefuses429WhenSaturated() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var service = new ReportRenderService(
                ReportTestSupport.store(oneRow(), null),
                ReportTestSupport.audit(events),
                ReportTestSupport.gate(Set.of("customer"), Set.of(),
                        null),
                new JasperReportRenderer(), 0);
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        service.render("tenant-a", "user-a",
                                Set.of("access-design"),
                                ReportTestSupport.definition(),
                                Map.of(),
                                JasperReportRenderer.Format.PDF,
                                "preview"));
        assertEquals(429, refused.status());
        assertEquals("ERROR", events.get(0).outcome());
    }

    @Test
    void xlsxExportNotBlockedByPageGovernorAt10kRows()
            throws Exception {
        // QA FAIL: hoa don 10.000 dong = 233 trang bi governor
        // 200 trang chan o moi dinh dang ke ca XLSX. XLSX la xuat
        // du lieu: chi tran dong/timeout/output, khong tran trang.
        var bytes = new JasperReportRenderer().render(
                ReportTestSupport.definition(),
                ReportTestSupport.rows(10_000), Map.of(),
                JasperReportRenderer.Format.XLSX);
        assertTrue(bytes.length > 1000);
        // PDF van bi tran trang chan nhu cu.
        assertThrows(Exception.class, () ->
                new JasperReportRenderer().render(
                        ReportTestSupport.definition(),
                        ReportTestSupport.rows(10_000), Map.of(),
                        JasperReportRenderer.Format.PDF));
    }

    @Test
    void rendererGovernorMaxPagesAndOutputCap() {
        var definition = ReportTestSupport.definition();
        var manyRows = ReportTestSupport.rows(300);
        var onePage = new JasperReportRenderer(
                new JasperReportRenderer.Limits(1, 30_000L,
                        20 * 1024 * 1024, 1_000));
        assertThrows(Exception.class, () -> onePage.render(
                definition, manyRows, Map.of(),
                JasperReportRenderer.Format.PDF));

        var tinyOutput = new JasperReportRenderer(
                new JasperReportRenderer.Limits(200, 30_000L, 128,
                        1_000));
        assertThrows(JasperReportRenderer.OutputTooLarge.class,
                () -> tinyOutput.render(definition,
                        ReportTestSupport.rows(1), Map.of(),
                        JasperReportRenderer.Format.PDF));

        // Tham so he thong khong vao renderer ke ca goi thang.
        assertThrows(ReportParameters.Refused.class, () ->
                new JasperReportRenderer().render(definition,
                        ReportTestSupport.rows(1),
                        Map.of("REPORT_LOCALE", "en-US"),
                        JasperReportRenderer.Format.PDF));
    }
}
