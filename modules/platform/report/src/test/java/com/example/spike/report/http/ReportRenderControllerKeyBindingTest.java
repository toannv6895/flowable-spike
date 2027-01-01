package com.example.spike.report.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportRenderService;
import com.example.spike.web.api.HeaderAccessService;

import tools.jackson.databind.ObjectMapper;

/**
 * The canonical ACL key is the one the server was told to render, so a body
 * that pairs a reportKey with a definition carrying a different key has no
 * honest meaning and must be refused before the service sees it.
 */
class ReportRenderControllerKeyBindingTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ReportRenderService service =
            mock(ReportRenderService.class);

    private ReportRenderController controller() {
        var audit = (AuditTrail) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {AuditTrail.class},
                (proxy, method, args) -> 1L);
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
        return new ReportRenderController(service, access);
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

    private byte[] json(Map<String, ?> body) {
        return mapper.writeValueAsBytes(body);
    }

    @Test
    void previewWithMismatchedReportKeyAndDefinitionKeyIs400() {
        var refused = assertThrows(ResponseStatusException.class, () ->
                controller().preview("user-a", "tenant-a",
                        "access-modeling-write",
                        json(Map.of("reportKey", "report-a",
                                "definition", Map.of("key",
                                        "report-b")))));
        assertEquals(400, refused.getStatusCode().value());
        verifyNoInteractions(service);
    }

    @Test
    void pagelessRowsWithMismatchedReportKeyAndDefinitionKeyIs400() {
        var refused = assertThrows(ResponseStatusException.class, () ->
                controller().pagelessRows("user-a", "tenant-a",
                        "access-modeling-write",
                        json(Map.of("reportKey", "report-a",
                                "definition", Map.of("key",
                                        "report-b")))));
        assertEquals(400, refused.getStatusCode().value());
        verifyNoInteractions(service);
    }

    @Test
    void matchingReportKeyBindsTheCanonicalAclKey() {
        var result = new ReportRenderService.RenderResult(
                new byte[] {1, 2, 3}, 1, 1, false, false, List.of(),
                JasperReportRenderer.Format.PDF, "real", 1, "hash");
        when(service.render(any(), any(), any(), any(), any(), any(),
                any(), anyBoolean(), any(), any())).thenReturn(result);
        controller().preview("user-a", "tenant-a",
                "access-modeling-write",
                json(Map.of("reportKey", "report-a", "definition",
                        Map.of("key", "report-a"))));
        verify(service).render(eq("tenant-a"), eq("user-a"),
                eq(Set.of("access-modeling-write")),
                eq(Map.of("key", "report-a")), eq(Map.of()),
                eq(JasperReportRenderer.Format.PDF), eq("preview"),
                eq(false), isNull(), eq("report-a"));
    }

    @Test
    void pagelessMatchingReportKeyBindsTheCanonicalAclKey() {
        var page = new ReportDatasetResolver.PageResult(List.of(), null,
                0, List.of(), List.of(), Map.of(), false, "real",
                List.of());
        when(service.pagelessRows(any(), any(), any(), any(), any(),
                any(), any(), any())).thenReturn(
                        new ReportRenderService.PagelessResult(page,
                                "hash", 1));
        controller().pagelessRows("user-a", "tenant-a",
                "access-modeling-write",
                json(Map.of("reportKey", "report-a", "definition",
                        Map.of("key", "report-a"))));
        verify(service).pagelessRows(eq("tenant-a"), eq("user-a"),
                eq(Set.of("access-modeling-write")),
                eq(Map.of("key", "report-a")), eq(Map.of()), any(),
                eq("report-a"), any());
    }

    @Test
    void overlongReportKeyIs400() {
        var refused = assertThrows(ResponseStatusException.class, () ->
                controller().preview("user-a", "tenant-a",
                        "access-modeling-write",
                        json(Map.of("reportKey", "k".repeat(129),
                                "definition", Map.of("key",
                                        "k".repeat(129))))));
        assertEquals(400, refused.getStatusCode().value());
        verifyNoInteractions(service);
    }
}
