package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.report.http.ReportRenderController;
import com.example.spike.web.api.HeaderAccessService;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/**
 * QA security regression 2026-12-25 (lat 2): sample watermark bat
 * buoc tren moi duong mau, controller malformed tra 400.
 */
class ReportQaSecurityRegression2Test {

    private ReportRenderService service(Set<Operation> allowed) {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        RecordPage page = new RecordPage(List.of(
                ReportTestSupport.view(Map.of("customer", "A",
                        "amount", "1000", "salary", "999"))), null, 1);
        return new ReportRenderService(
                ReportTestSupport.store(page, null),
                ReportTestSupport.audit(events),
                ReportTestSupport.gateAllowing(allowed),
                ReportTestSupport.policyStore());
    }

    private String pdfText(byte[] bytes) throws Exception {
        PdfReader reader = new PdfReader(bytes);
        try {
            return new PdfTextExtractor(reader).getTextFromPage(1);
        } finally {
            reader.close();
        }
    }


    /** Watermark prints as a diagonal raster; oracle = image
     *  XObject on page 1 (text layer no longer carries it). */
    private static boolean pdfHasImage(byte[] pdf) throws Exception {
        com.lowagie.text.pdf.PdfReader reader =
                new com.lowagie.text.pdf.PdfReader(pdf);
        try {
            var resources = reader.getPageN(1).getAsDict(
                    com.lowagie.text.pdf.PdfName.RESOURCES);
            var xobjects = resources == null ? null
                    : resources.getAsDict(
                            com.lowagie.text.pdf.PdfName.XOBJECT);
            if (xobjects == null) {
                return false;
            }
            for (var key : xobjects.getKeys()) {
                var obj = com.lowagie.text.pdf.PdfReader
                        .getPdfObject(xobjects.get(key));
                if (obj instanceof
                        com.lowagie.text.pdf.PdfDictionary dict
                        && com.lowagie.text.pdf.PdfName.IMAGE
                                .equals(dict.getAsName(
                                        com.lowagie.text.pdf
                                                .PdfName.SUBTYPE))) {
                    return true;
                }
            }
            return false;
        } finally {
            reader.close();
        }
    }

    @Test
    void draftSamplePdfCarriesForcedWatermark() throws Exception {
        var result = service(Set.of(Operation.READ)).render(
                "tenant-a", "user-a", Set.of(),
                ReportTestSupport.definition(), Map.of(),
                JasperReportRenderer.Format.PDF, "preview.sample",
                true, ReportTestSupport.rows(2));
        assertTrue(result.sample());
        // Watermark prints as a diagonal raster (canvas parity),
        // so the PDF oracle is an image XObject, not text.
        assertTrue(pdfHasImage(result.bytes()),
                "sample watermark raster missing");
    }

    @Test
    void syntheticPreviewWithoutExportCarriesWatermark()
            throws Exception {
        var result = service(Set.of(Operation.READ)).render(
                "tenant-a", "user-a", Set.of(),
                ReportTestSupport.definition(), Map.of(),
                JasperReportRenderer.Format.PDF, "preview");
        assertEquals("sample", result.mode());
        assertEquals(0, result.rowCount());
        assertTrue(pdfHasImage(result.bytes()),
                "synthetic sample watermark raster missing");
    }

    @Test
    void controllerMalformedRowsAndParametersAre400()
            throws Exception {
        HeaderAccessService access = new HeaderAccessService() {
            public Identity identity(String user, String tenant,
                                     String groups) {
                return new Identity() {
                    public String userId() { return user; }
                    public String tenantId() { return tenant; }
                    public Set<String> groups() { return Set.of(); }
                    public boolean isSystem() { return false; }
                    public boolean isUnauthenticated() {
                        return user == null;
                    }
                    public String effectiveTenant() { return tenant; }
                };
            }
            public boolean hasAccessForms(Identity i) { return true; }
            public void requireAccessForms(Identity i) { }
        };
        var controller = new ReportRenderController(
                service(Set.of(Operation.READ, Operation.EXPORT)),
                access);
        String definition = new tools.jackson.databind.ObjectMapper()
                .writeValueAsString(ReportTestSupport.definition());
        var rows = assertThrows(ResponseStatusException.class,
                () -> controller.previewSample("user-a", "tenant-a",
                        "", ("{\"definition\":" + definition
                                + ",\"rows\":[1,2]}")
                                .getBytes(StandardCharsets.UTF_8)));
        assertEquals(400, rows.getStatusCode().value());
        var parameters = assertThrows(ResponseStatusException.class,
                () -> controller.preview("user-a", "tenant-a", "",
                        ("{\"definition\":" + definition
                                + ",\"parameters\":[1]}")
                                .getBytes(StandardCharsets.UTF_8)));
        assertEquals(400, parameters.getStatusCode().value());
    }
}
