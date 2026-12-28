package com.example.spike.report.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.web.api.HeaderAccessService;

import tools.jackson.databind.ObjectMapper;

/** Controller: body/definition cap, no-store, filename, sample. */
class ReportRenderControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private ReportRenderController controller(
            List<AuditTrail.AuditEvent> events) {
        var store = (com.example.spike.recordstore.api.RecordStore)
                Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[] {com.example.spike.recordstore.api.RecordStore.class},
                        (proxy, method, args) -> {
                            throw new UnsupportedOperationException(
                                    method.getName());
                        });
        var audit = (AuditTrail) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {AuditTrail.class},
                (proxy, method, args) -> {
                    if (args != null && args.length == 1
                            && args[0] instanceof
                                    AuditTrail.AuditEvent event) {
                        events.add(event);
                    }
                    return 1L;
                });
        var access = (HeaderAccessService) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {HeaderAccessService.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("identity")) {
                        return identity();
                    }
                    throw new UnsupportedOperationException(
                            method.getName());
                });
        return new ReportRenderController(
                new ReportRenderService(store, audit), access);
    }

    private HeaderAccessService.Identity identity() {
        return new HeaderAccessService.Identity() {
            @Override public String userId() { return "user-a"; }
            @Override public String tenantId() { return "tenant-a"; }
            @Override public Set<String> groups() {
                return Set.of("access-modeling-write");
            }
            @Override public boolean isSystem() { return false; }
            @Override public boolean isUnauthenticated() { return false; }
            @Override public String effectiveTenant() {
                return "tenant-a";
            }
        };
    }

    private byte[] body(Map<String, Object> payload) {
        return mapper.writeValueAsBytes(payload);
    }

    private Map<String, Object> definition() {
        return Map.of(
                "schemaVersion", 1, "key", "hoa-don",
                "name", "Hoá đơn", "locale", "vi-VN",
                "page", Map.of("size", "A4",
                        "orientation", "PORTRAIT",
                        "margins", Map.of(
                                "top", Map.of("value", 12,
                                        "unit", "mm"),
                                "right", Map.of("value", 12,
                                        "unit", "mm"),
                                "bottom", Map.of("value", 12,
                                        "unit", "mm"),
                                "left", Map.of("value", 12,
                                        "unit", "mm"))),
                "dataset", Map.of("sourceType", "RECORD_TYPE",
                        "sourceKey", "invoice", "maxRows", 100,
                        "fields", List.of(Map.of("key", "customer",
                                "label", "Khách", "type", "STRING"))),
                "bands", List.of(Map.of("key", "detail",
                        "type", "DETAIL",
                        "height", Map.of("value", 8, "unit", "mm"),
                        "elements", List.of(Map.of("key", "c",
                                "type", "FIELD",
                                "expression", Map.of("kind", "FIELD",
                                        "ref", "customer"),
                                "x", Map.of("value", 0, "unit", "mm"),
                                "y", Map.of("value", 0, "unit", "mm"),
                                "width", Map.of("value", 100,
                                        "unit", "mm"),
                                "height", Map.of("value", 6,
                                        "unit", "mm"))))));
    }

    @Test
    void samplePreviewNoStoreAndSanitizedFilename() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var response = controller(events).previewSample("user-a",
                "tenant-a", "access-modeling-write",
                body(Map.of("definition", definition(), "rows",
                        List.of(Map.of("customer", "Mẫu")))));
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getHeaders()
                .getCacheControl().contains("no-store"));
        assertEquals("true", response.getHeaders()
                .getFirst("X-Report-Sample"));
        String disposition = response.getHeaders()
                .getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertTrue(disposition.contains("hoa-don.pdf"));
        assertTrue(!disposition.contains(".."));
        assertEquals("hoa-don", ReportRenderController
                .sanitizeFileName("../../hoa-don"));
        assertEquals("bao-cao", ReportRenderController
                .sanitizeFileName("..."));
    }

    @Test
    void printRefusesSampleRows() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class, () ->
                        controller(events).print("user-a", "tenant-a",
                                "access-modeling-write",
                                body(Map.of("definition",
                                        definition(), "rows",
                                        List.of(Map.of("customer",
                                                "Mẫu"))))));
        assertTrue(refused.getMessage().contains("mẫu"));
        assertTrue(events.get(0).detail().contains("sample=true"));
    }

    @Test
    void bodyAndDefinitionCaps() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        byte[] huge = new byte[ReportRenderController
                .MAX_BODY_BYTES + 1];
        java.util.Arrays.fill(huge, (byte) 32);
        var bodyRefused = assertThrows(
                ResponseStatusException.class, () ->
                        controller(events).preview("user-a",
                                "tenant-a", "access-design", huge));
        assertEquals(413, bodyRefused.getStatusCode().value());

        Map<String, Object> bigDefinition =
                new java.util.HashMap<>(definition());
        bigDefinition.put("name", "x".repeat(300_000));
        var definitionRefused = assertThrows(
                ResponseStatusException.class, () ->
                        controller(events).preview("user-a",
                                "tenant-a", "access-design",
                                body(Map.of("definition",
                                        bigDefinition))));
        assertEquals(413, definitionRefused.getStatusCode().value());
    }

    @Test
    void pagelessRowsRefusesClientRowsAndSample() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var rowsRefused = assertThrows(
                ResponseStatusException.class, () ->
                        controller(events).pagelessRows("user-a",
                                "tenant-a",
                                "access-modeling-write",
                                body(Map.of("definition",
                                        definition(), "rows",
                                        List.of(Map.of("customer",
                                                "Mẫu"))))));
        assertEquals(400, rowsRefused.getStatusCode().value());
        var sampleRefused = assertThrows(
                ResponseStatusException.class, () ->
                        controller(events).pagelessRows("user-a",
                                "tenant-a",
                                "access-modeling-write",
                                body(Map.of("definition",
                                        definition(),
                                        "sample", true))));
        assertEquals(400, sampleRefused.getStatusCode().value());
    }

    @Test
    void validateEndpointReturnsErrorsNoStore() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var response = controller(events).validate("user-a",
                "tenant-a", "access-modeling-write",
                body(Map.of("definition", definition())));
        assertEquals(Boolean.TRUE, response.getBody().get("valid"));
        assertTrue(response.getHeaders().getCacheControl()
                .contains("no-store"));
        String json = new String(mapper.writeValueAsBytes(
                response.getBody()), StandardCharsets.UTF_8);
        assertTrue(json.contains("valid"));
    }
    @Test
    void catalogBodyCarriesSortableToDesigner() {
        var catalog = new ReportDatasetResolver.Catalog(
                "RECORD_TYPE", "invoice",
                List.of(new ReportDatasetResolver.CatalogField(
                        "ma", "Ma", "STRING", false, false, false),
                        new ReportDatasetResolver.CatalogField(
                                "createdAt", "createdAt", "DATETIME",
                                false, false, true)),
                List.of(new ReportDatasetResolver.CatalogDetail(
                        "lines", "Lines", "line",
                        List.of(new ReportDatasetResolver.CatalogField(
                                "qty", "Qty", "NUMBER",
                                false, false, false)))));
        var body = ReportRenderController.catalogBody(catalog);
        var fields = (List<Map<String, Object>>) body.get("fields");
        assertEquals(false, fields.get(0).get("sortable"));
        assertEquals(true, fields.get(1).get("sortable"));
        var details = (List<Map<String, Object>>) body.get("details");
        var child = (List<Map<String, Object>>) details.get(0)
                .get("fields");
        assertEquals(false, child.get(0).get("sortable"));
    }

}
