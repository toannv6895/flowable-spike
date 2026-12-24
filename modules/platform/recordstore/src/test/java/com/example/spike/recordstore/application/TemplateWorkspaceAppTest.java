package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Workspace/app đích khai trong manifest gói template: loader
 * nhận đủ cặp workspace+app, chặn khai nửa vời/mã xấu; nhân bản
 * hậu tố đổi cả mã workspace/app; gói cũ không khai giữ null
 * (hành vi app mặc định cũ).
 */
class TemplateWorkspaceAppTest {

    private static final String TYPES = """
            [{"typeKey":"thing","labels":{"vi":"Vật","en":"Thing"},
              "initialStatus":"ACTIVE","allowedGroups":["sales"],
              "fields":[{"name":"code","typeRef":"string",
                "labels":{"vi":"Mã","en":"Code"},"required":true}],
              "transitions":[]}]
            """;

    private TemplatePackage load(String manifest) {
        return new TemplatePackageLoader().load(Map.of(
                "template.json", manifest, "types.json", TYPES));
    }

    @Test
    void manifestWorkspaceAppParsed() {
        TemplatePackage pkg = load("""
                {"templateKey":"crm","version":1,
                 "labels":{"vi":"CRM","en":"CRM"},
                 "workspace":{"key":"crm",
                   "labels":{"vi":"CRM","en":"CRM"}},
                 "app":{"key":"crmApp",
                   "labels":{"vi":"CRM","en":"CRM"}}}
                """);
        assertEquals("crm", pkg.workspaceApp().workspaceKey());
        assertEquals("crmApp", pkg.workspaceApp().appKey());
        assertEquals("CRM", pkg.workspaceApp().workspaceName());
        assertEquals("CRM", pkg.workspaceApp().appName());
    }

    @Test
    void manifestWithoutWorkspaceAppStaysNull() {
        TemplatePackage pkg = load("""
                {"templateKey":"old","version":1,
                 "labels":{"vi":"Cũ","en":"Old"}}
                """);
        assertNull(pkg.workspaceApp());
    }

    @Test
    void halfDeclaredWorkspaceAppRejected() {
        assertThrows(RecordStoreException.class, () -> load("""
                {"templateKey":"crm","version":1,
                 "labels":{"vi":"CRM","en":"CRM"},
                 "workspace":{"key":"crm",
                   "labels":{"vi":"CRM","en":"CRM"}}}
                """));
    }

    @Test
    void badWorkspaceKeyRejected() {
        assertThrows(RecordStoreException.class, () -> load("""
                {"templateKey":"crm","version":1,
                 "labels":{"vi":"CRM","en":"CRM"},
                 "workspace":{"key":"1crm",
                   "labels":{"vi":"CRM","en":"CRM"}},
                 "app":{"key":"crmApp",
                   "labels":{"vi":"CRM","en":"CRM"}}}
                """));
    }

    @Test
    void cloneSuffixRenamesWorkspaceApp() {
        TemplatePackage pkg = new TemplatePackage("crm", 1,
                Map.of("vi", "CRM"), Map.of(), Map.of(),
                new TemplatePackage.WorkspaceApp("crm",
                        Map.of("vi", "CRM"), "crmApp",
                        Map.of("vi", "CRM")),
                List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of());
        TemplateInstallExecutor executor =
                new TemplateInstallExecutor(null, null, null, null);
        TemplatePackage clone = executor.renamed(pkg, "_x");
        assertEquals("crm_x", clone.workspaceApp().workspaceKey());
        assertEquals("crmApp_x", clone.workspaceApp().appKey());
        assertEquals("CRM", clone.workspaceApp().appName());
    }
}
