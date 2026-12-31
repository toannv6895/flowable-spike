package com.example.spike.report.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.report.application.ReportSharedStyleRegistry;
import com.example.spike.report.application.ReportSpiRegistry;
import com.example.spike.report.application.ReportTenantFontRegistry;
import com.example.spike.web.api.HeaderAccessService;

/**
 * QA MISSING F-05: a tenant admin must not publish a shared
 * style/font into another tenant (or GLOBAL). The "admin"
 * group is tenant-scoped; there is no explicit global-admin
 * mechanism in the identity contract, so cross-tenant writes
 * fail closed and are audited. Own-tenant writes still work.
 */
class ReportPlatformControllerScopeTest {

    private final List<AuditTrail.AuditEvent> events =
            new ArrayList<>();
    private final ReportSharedStyleRegistry styles =
            new ReportSharedStyleRegistry(
                    (ReportSharedStyleRegistry.Store) null);
    private final ReportSpiRegistry spi = new ReportSpiRegistry();
    private final ReportTenantFontRegistry fonts =
            new ReportTenantFontRegistry(
                    (ReportTenantFontRegistry.Store) null);

    private ReportPlatformController controller(
            String tenant, Set<String> groups, boolean system) {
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
        HeaderAccessService.Identity identity =
                new HeaderAccessService.Identity() {
                    @Override public String userId() {
                        return "admin-a";
                    }
                    @Override public String tenantId() {
                        return tenant;
                    }
                    @Override public Set<String> groups() {
                        return groups;
                    }
                    @Override public boolean isSystem() {
                        return system;
                    }
                    @Override public boolean isUnauthenticated() {
                        return false;
                    }
                    @Override public String effectiveTenant() {
                        return tenant;
                    }
                };
        var access = (HeaderAccessService) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {HeaderAccessService.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("identity")) {
                        return identity;
                    }
                    throw new UnsupportedOperationException(
                            method.getName());
                });
        return new ReportPlatformController(
                spi, styles, fonts, access,
                audit);
    }

    private static byte[] json(String body) {
        return body.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void tenantAdminCannotPublishStyleCrossTenantOrGlobal() {
        var controller = controller("default",
                Set.of("admin", "access-modeling-write"), false);
        // QA repro: admin of tenant "default" publishing into
        // "miss29-other" used to return 200 and the other tenant
        // could list the style.
        ResponseStatusException cross = assertThrows(
                ResponseStatusException.class,
                () -> controller.publishSharedStyle(
                        "admin-a", "default", "admin",
                        json("{\"key\":\"miss29-brand\","
                                + "\"tenantScope\":\"miss29-other\","
                                + "\"label\":\"Brand\","
                                + "\"props\":{\"color\":\"#1d4ed8\"}}")));
        assertEquals(HttpStatus.FORBIDDEN, cross.getStatusCode());
        assertTrue(styles.listForTenant("miss29-other").isEmpty());
        // GLOBAL is visible to every tenant: same fail-closed
        // rule until an explicit global-admin mechanism exists.
        ResponseStatusException global = assertThrows(
                ResponseStatusException.class,
                () -> controller.publishSharedStyle(
                        "admin-a", "default", "admin",
                        json("{\"key\":\"miss29-brand\","
                                + "\"tenantScope\":\"GLOBAL\","
                                + "\"label\":\"Brand\","
                                + "\"props\":{\"color\":\"#1d4ed8\"}}")));
        assertEquals(HttpStatus.FORBIDDEN, global.getStatusCode());
        assertTrue(styles.listForTenant("miss29-other").isEmpty());
        // Both denials audited as failures.
        assertEquals(2, events.stream()
                .filter(e -> e.action().equals(
                        "report.shared-style.publish")
                        && e.detail() != null
                        && e.detail().contains("cross-tenant"))
                .count(), events.toString());
        // Own tenant (explicit scope and defaulted scope) works.
        var own = controller.publishSharedStyle(
                "admin-a", "default", "admin",
                json("{\"key\":\"miss29-brand\","
                        + "\"tenantScope\":\"default\","
                        + "\"label\":\"Brand\","
                        + "\"props\":{\"color\":\"#1d4ed8\"}}"));
        assertEquals(HttpStatus.OK, own.getStatusCode());
        var defaulted = controller.publishSharedStyle(
                "admin-a", "default", "admin",
                json("{\"key\":\"miss29-brand-2\","
                        + "\"label\":\"Brand\","
                        + "\"props\":{\"color\":\"#1d4ed8\"}}"));
        assertEquals(HttpStatus.OK, defaulted.getStatusCode());
        assertEquals(2, styles.listForTenant("default").size());
        assertTrue(styles.listForTenant("miss29-other").isEmpty());
    }

    @Test
    void tenantAdminCannotUploadFontCrossTenantOrGlobal() {
        var controller = controller("default",
                Set.of("admin", "access-modeling-write"), false);
        for (String scope : List.of("miss29-other", "GLOBAL")) {
            ResponseStatusException denied = assertThrows(
                    ResponseStatusException.class,
                    () -> controller.uploadTenantFont(
                            "admin-a", "default", "admin",
                            json("{\"key\":\"miss29-font\","
                                    + "\"tenantScope\":\"" + scope
                                    + "\",\"contentBase64\":\"\"}")),
                    scope);
            assertEquals(HttpStatus.FORBIDDEN,
                    denied.getStatusCode(), scope);
        }
        assertTrue(fonts.listForTenant("miss29-other").isEmpty());
        assertEquals(2, events.stream()
                .filter(e -> e.action().equals(
                        "report.tenant-font.upload")
                        && e.detail() != null
                        && e.detail().contains("cross-tenant"))
                .count(), events.toString());
    }

    private static String spiJson(String scope) {
        String q = String.valueOf((char) 34);
        return "{" + q + "key" + q + ":" + q + "rbass31-spi" + q
                + "," + q + "kind" + q + ":" + q + "ELEMENT" + q
                + "," + q + "version" + q + ":1"
                + (scope == null ? "" : "," + q + "tenantScope" + q
                        + ":" + q + scope + q)
                + "," + q + "binding" + q + ":" + q
                + "AMOUNT_WORDS_VI" + q + "," + q + "label" + q
                + ":" + q + "X" + q + "}";
    }

    @Test
    void tenantAdminCannotRegisterOrTransitionSpiCrossTenantOrGlobal() {
        var controller = controller("tenant-a",
                Set.of("admin", "access-modeling-write"), false);
        for (String scope : List.of("GLOBAL", "tenant-b")) {
            ResponseStatusException denied = assertThrows(
                    ResponseStatusException.class,
                    () -> controller.register("admin-a", "tenant-a",
                            "admin", json(spiJson(scope))), scope);
            assertEquals(HttpStatus.FORBIDDEN,
                    denied.getStatusCode(), scope);
        }
        assertThrows(ResponseStatusException.class,
                () -> controller.register("admin-a", "tenant-a",
                        "admin", json(spiJson(null))));
        var own = controller.register("admin-a", "tenant-a", "admin",
                json(spiJson("tenant-a")));
        assertEquals(HttpStatus.OK, own.getStatusCode());
        assertEquals(HttpStatus.OK, controller.transition(
                "admin-a", "tenant-a", "admin",
                "rbass31-spi", 1, "approve").getStatusCode());
        var other = controller("tenant-b",
                Set.of("admin", "access-modeling-write"), false);
        assertThrows(ResponseStatusException.class,
                () -> other.transition("admin-b", "tenant-b", "admin",
                        "rbass31-spi", 1, "revoke"));
        String globalKey = spi.listForTenant("tenant-a").stream()
                .filter(d -> "GLOBAL".equals(d.tenantScope()))
                .findFirst().orElseThrow().key();
        int globalVersion = spi.listForTenant("tenant-a").stream()
                .filter(d -> d.key().equals(globalKey))
                .findFirst().orElseThrow().version();
        assertThrows(ResponseStatusException.class,
                () -> controller.transition("admin-a", "tenant-a",
                        "admin", globalKey, globalVersion, "revoke"));
    }
    @Test
    void nonAdminOwnTenantStillWorksCrossTenantDenied() {
        var controller = controller("tenant-a",
                Set.of("access-modeling-write"), false);
        var own = controller.publishSharedStyle(
                "user-a", "tenant-a", "access-modeling-write",
                json("{\"key\":\"brand-heading\","
                        + "\"label\":\"Heading\","
                        + "\"props\":{\"bold\":true}}"));
        assertEquals(HttpStatus.OK, own.getStatusCode());
        assertThrows(ResponseStatusException.class,
                () -> controller.publishSharedStyle(
                        "user-a", "tenant-a",
                        "access-modeling-write",
                        json("{\"key\":\"brand-heading\","
                                + "\"tenantScope\":\"tenant-b\","
                                + "\"label\":\"Heading\","
                                + "\"props\":{\"bold\":true}}")));
    }
}
