package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.access.AppAccessService;
import com.example.spike.identity.access.StepUpGuard;
import com.example.spike.identity.admin.IdentityAdminAuditEntity;
import com.example.spike.identity.admin.IdentityAdminAuditRepository;
import com.example.spike.identity.admin.IdentityAdminService;
import com.example.spike.identity.admin.IdentityProviderConfigEntity;
import com.example.spike.identity.admin.IdentityProviderConfigRepository;
import com.example.spike.identity.admin.IdentityProviderSettings;
import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.OidcClientService;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.org.api.OrgController;
import com.example.spike.org.api.OrgException;
import com.example.spike.org.application.OrgDirectoryService;
import com.example.spike.org.application.OrgRoutingService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * P0 fail-closed, Dev A slice (DL-P0-01/02/03/11): production profile
 * startup matrix, DB/activate dev-header rejection with audit, empty
 * identity is never admin/system in the identity-admin and org gates,
 * and the step-up break-glass exists only in the dev profile. Unit
 * tests only (no Spring context): the startup validator is pure and
 * the gates are exercised directly. Error code/status/message for a
 * declared-but-unprivileged caller are pinned unchanged; an empty
 * caller now receives exactly that error.
 */
class P0IdentityFailClosedTest {

    // ------------------------------------------------------------ helpers

    private static MockEnvironment env(String... activeProfiles) {
        MockEnvironment env = new MockEnvironment();
        env.setDefaultProfiles("dev");
        if (activeProfiles.length > 0) {
            env.setActiveProfiles(activeProfiles);
        }
        return env;
    }

    private static IdentityProperties props(String mode, boolean cookieSecure,
            List<IdentityProperties.User> users) {
        IdentityProperties p = new IdentityProperties();
        p.setMode(mode);
        p.getOidc().setSessionCookieSecure(cookieSecure);
        p.setUsers(users);
        return p;
    }

    private static IdentityProperties.User user(String id, String... groups) {
        return new IdentityProperties.User(id, id, id + "@example.com",
                List.of(groups), "default");
    }

    private static IdentityAdminService adminService(MockEnvironment env,
            IdentityProviderConfigRepository configs,
            IdentityAdminAuditRepository audits) {
        return new IdentityAdminService(
                props("oidc", true, List.of(user("root", "admin"))), env,
                mock(OidcClientService.class), configs, audits,
                mock(AuditTrail.class), mock(TenantProviderRegistry.class));
    }

    private static IdentityProviderSettings settings(String mode) {
        return new IdentityProviderSettings(mode, "generic",
                "https://idp.example.com", null, null, null, null, null,
                null, null, null, "client-1", null,
                "https://app.example.com/api/identity/callback", null,
                "openid profile", null, null, null, null, null, null,
                "default", false, null, null, null);
    }

    // ------------------------------------------------- startup matrix

    @Test
    void startupMatrixDevProfile() {
        // Default profile is dev: local/test unchanged.
        assertDoesNotThrow(() -> props("dev-header", false,
                List.of(user("olivia", "access-design", "access-hub")))
                .validateStartup(env()));
        assertDoesNotThrow(() -> props("dev-header", false, List.of())
                .validateStartup(env("dev")));
        assertDoesNotThrow(() -> props("oidc", false, List.of())
                .validateStartup(env("dev")));
        // Dev identity on a real DB is a legitimate test deployment.
        assertDoesNotThrow(() -> props("dev-header", false, List.of())
                .validateStartup(env("dev", "postgres")));
    }

    @Test
    void startupMatrixModeTypoFailsEverywhere() {
        for (String[] profiles : new String[][]{{}, {"dev"}, {"prod"},
                {"postgres"}}) {
            var e = assertThrows(IllegalStateException.class,
                    () -> props("oidcc", true, List.of())
                            .validateStartup(env(profiles)));
            assertTrue(e.getMessage().contains("spike.identity.mode"),
                    e.getMessage());
        }
        assertThrows(IllegalStateException.class,
                () -> props(" ", true, List.of()).validateStartup(env("dev")));
        assertThrows(IllegalStateException.class,
                () -> props(null, true, List.of()).validateStartup(env("dev")));
    }

    @Test
    void startupMatrixDevHeaderOutsideDevFails() {
        for (String[] profiles : new String[][]{{"prod"}, {"postgres"},
                {"prod", "dev"}, {"staging"}}) {
            var e = assertThrows(IllegalStateException.class,
                    () -> props("dev-header", true,
                            List.of(user("root", "admin")))
                            .validateStartup(env(profiles)));
            assertTrue(e.getMessage().contains("dev-header"),
                    e.getMessage());
        }
    }

    @Test
    void startupMatrixProductionCookieAndSeed() {
        // Prod + oidc + insecure cookie fails.
        var cookie = assertThrows(IllegalStateException.class,
                () -> props("oidc", false, List.of())
                        .validateStartup(env("prod")
                                .withProperty(
                                        "spike.identity.directory.type",
                                        "keycloak")));
        assertTrue(cookie.getMessage().contains("session-cookie-secure"),
                cookie.getMessage());
        // Postgres alone is production-grade for cookie/seed too.
        assertThrows(IllegalStateException.class,
                () -> props("oidc", false, List.of())
                        .validateStartup(env("postgres")
                                .withProperty(
                                        "spike.identity.directory.type",
                                        "keycloak")));
        // Prod + local directory + no configured users: the built-in
        // seed fallback would apply, so startup fails.
        var seed = assertThrows(IllegalStateException.class,
                () -> props("oidc", true, List.of())
                        .validateStartup(env("prod")));
        assertTrue(seed.getMessage().contains("seed"), seed.getMessage());
        // Prod + local directory + dev seed user fails.
        assertThrows(IllegalStateException.class,
                () -> props("oidc", true,
                        List.of(user("olivia", "access-hub")))
                        .validateStartup(env("prod")));
        // Prod done right passes: oidc, Secure cookie, real directory.
        assertDoesNotThrow(() -> props("oidc", true, List.of())
                .validateStartup(env("prod").withProperty(
                        "spike.identity.directory.type", "keycloak")));
        // Prod + local directory with real configured users passes.
        assertDoesNotThrow(() -> props("oidc", true,
                List.of(user("alice", "access-forms")))
                .validateStartup(env("prod")));
    }

    @Test
    void startupReadsEnvModeNotDbMutatedField() {
        // A DB config applied to the mutable field must not mask an
        // env mode that is invalid for the profile.
        MockEnvironment prod = env("prod").withProperty(
                "spike.identity.mode", "dev-header")
                .withProperty("spike.identity.directory.type", "keycloak");
        assertThrows(IllegalStateException.class,
                () -> props("oidc", true, List.of()).validateStartup(prod));
    }

    // ------------------------------------------ identity-admin gate

    @Test
    void requireAdminEmptyGroupsNeverAdmin() {
        for (MockEnvironment e : List.of(env("dev"), env("prod"))) {
            IdentityAdminService service = adminService(e,
                    mock(IdentityProviderConfigRepository.class),
                    mock(IdentityAdminAuditRepository.class));
            for (Set<String> groups : List.of(Set.<String>of(),
                    Set.of("__oidc_no_groups__"), Set.of("approvers"))) {
                var ex = assertThrows(IdentityException.class,
                        () -> service.requireAdmin(groups));
                assertEquals("IDENTITY_FORBIDDEN", ex.getErrorCode());
                assertEquals(403, ex.getStatus());
                assertEquals("admin or access-identity-admin group required",
                        ex.getMessage());
            }
            var nullGroups = assertThrows(IdentityException.class,
                    () -> service.requireAdmin(null));
            assertEquals(403, nullGroups.getStatus());
            assertDoesNotThrow(() -> service.requireAdmin(Set.of("admin")));
            assertDoesNotThrow(() -> service.requireAdmin(
                    Set.of("access-identity-admin")));
            assertDoesNotThrow(() -> service.requireAdmin(
                    Set.of("approvers", "admin")));
        }
    }

    @Test
    void activateDevHeaderOutsideDevRejectedAndAudited() {
        IdentityProviderConfigRepository configs =
                mock(IdentityProviderConfigRepository.class);
        IdentityAdminAuditRepository audits =
                mock(IdentityAdminAuditRepository.class);
        when(configs.findByTenantId(any())).thenReturn(Optional.empty());
        when(configs.save(any())).thenAnswer(i -> i.getArgument(0));
        IdentityAdminService service =
                adminService(env("prod"), configs, audits);

        assertTrue(service.validationErrors(settings("dev-header"))
                .stream().anyMatch(m -> m.contains("dev-header")
                        && m.contains("dev profile")));
        var ex = assertThrows(IdentityException.class, () -> service
                .activate("default", "root", settings("dev-header")));
        assertEquals("IDENTITY_CONFIG_TEST_FAILED", ex.getErrorCode());
        assertEquals(422, ex.getStatus());

        ArgumentCaptor<IdentityAdminAuditEntity> captor =
                ArgumentCaptor.forClass(IdentityAdminAuditEntity.class);
        verify(audits, org.mockito.Mockito.atLeastOnce())
                .save(captor.capture());
        assertTrue(captor.getAllValues().stream().anyMatch(
                a -> "ACTIVATE_REJECTED".equals(a.getAction())),
                "activate rejection must be audited");
    }

    @Test
    void activateDevHeaderInDevStillValidates() {
        IdentityAdminService service = adminService(env("dev"),
                mock(IdentityProviderConfigRepository.class),
                mock(IdentityAdminAuditRepository.class));
        assertTrue(service.validationErrors(settings("dev-header"))
                .isEmpty());
    }

    @Test
    void dbDevHeaderConfigNotLoadedOutsideDevAndAudited() throws Exception {
        IdentityProviderConfigRepository configs =
                mock(IdentityProviderConfigRepository.class);
        IdentityAdminAuditRepository audits =
                mock(IdentityAdminAuditRepository.class);
        IdentityProviderConfigEntity entity =
                new IdentityProviderConfigEntity();
        entity.setTenantId("default");
        entity.setActiveJson("{\"mode\":\"dev-header\","
                + "\"preset\":\"generic\","
                + "\"opaqueTokenIntrospection\":false}");
        when(configs.findByTenantId("default"))
                .thenReturn(Optional.of(entity));
        IdentityProperties properties =
                props("oidc", true, List.of(user("root", "admin")));
        IdentityAdminService service = new IdentityAdminService(properties,
                env("prod"), mock(OidcClientService.class), configs, audits,
                mock(AuditTrail.class), mock(TenantProviderRegistry.class));

        var load = IdentityAdminService.class
                .getDeclaredMethod("loadActiveOnStartup");
        load.setAccessible(true);
        load.invoke(service);

        assertEquals("oidc", properties.getMode(),
                "DB dev-header config must not lower the runtime mode");
        ArgumentCaptor<IdentityAdminAuditEntity> captor =
                ArgumentCaptor.forClass(IdentityAdminAuditEntity.class);
        verify(audits).save(captor.capture());
        assertEquals("ACTIVATE_REJECTED", captor.getValue().getAction());
    }

    @Test
    void dbUnknownModeConfigNotLoadedInDev() throws Exception {
        IdentityProviderConfigRepository configs =
                mock(IdentityProviderConfigRepository.class);
        IdentityAdminAuditRepository audits =
                mock(IdentityAdminAuditRepository.class);
        IdentityProviderConfigEntity entity =
                new IdentityProviderConfigEntity();
        entity.setTenantId("default");
        entity.setActiveJson("{\"mode\":\"oidcc\",\"preset\":\"generic\","
                + "\"opaqueTokenIntrospection\":false}");
        when(configs.findByTenantId("default"))
                .thenReturn(Optional.of(entity));
        IdentityProperties properties =
                props("dev-header", false, List.of());
        IdentityAdminService service = new IdentityAdminService(properties,
                env("dev"), mock(OidcClientService.class), configs, audits,
                mock(AuditTrail.class), mock(TenantProviderRegistry.class));

        var load = IdentityAdminService.class
                .getDeclaredMethod("loadActiveOnStartup");
        load.setAccessible(true);
        load.invoke(service);

        assertEquals("dev-header", properties.getMode());
        verify(audits).save(any());
    }

    // ------------------------------------------------------- org gate

    @Test
    void orgGateEmptyGroupsFailClosed() {
        OrgDirectoryService directory = mock(OrgDirectoryService.class);
        when(directory.listUnits(any())).thenReturn(List.of());
        OrgController controller = new OrgController(directory,
                mock(OrgRoutingService.class));

        for (String groups : new String[]{null, "", "  ", ",",
                "__oidc_no_groups__"}) {
            var read = assertThrows(OrgException.class,
                    () -> controller.listUnits("default", null, groups));
            assertEquals("ORG_FORBIDDEN", read.getErrorCode());
            assertEquals(403, read.getStatus());
            assertEquals("You do not have permission for this action",
                    read.getMessage());
            var write = assertThrows(OrgException.class,
                    () -> controller.createUnit("default", null, groups,
                            null));
            assertEquals("ORG_FORBIDDEN", write.getErrorCode());
            assertEquals(403, write.getStatus());
            assertEquals("admin or access-identity-admin group required",
                    write.getMessage());
        }
        // Declared but unprivileged: read allowed (DL-P0-11 keeps
        // any-real-group read), write forbidden with the same error.
        assertDoesNotThrow(
                () -> controller.listUnits("default", null, "approvers"));
        assertThrows(OrgException.class,
                () -> controller.createUnit("default", null, "approvers",
                        null));
        // Sufficient groups pass both gates.
        assertDoesNotThrow(
                () -> controller.listUnits("default", null, "admin"));
        assertDoesNotThrow(() -> controller.createUnit("default", null,
                "access-identity-admin", null));
    }

    // ---------------------------------------------------- step-up gate

    @Test
    void stepUpBreakGlassOnlyInDev() {
        AppAccessService access = mock(AppAccessService.class);
        MockHttpServletRequest request = new MockHttpServletRequest();

        StepUpGuard dev = new StepUpGuard(access, env("dev"));
        assertDoesNotThrow(
                () -> dev.require("default", "deploy", request));
        assertDoesNotThrow(
                () -> dev.requireStepUpPolicyChange("default", request));

        for (MockEnvironment e : List.of(env("prod"), env("postgres"))) {
            StepUpGuard guard = new StepUpGuard(access, e);
            var ex = assertThrows(IdentityException.class,
                    () -> guard.require("default", "deploy", request));
            assertEquals("IDENTITY_UNAUTHENTICATED", ex.getErrorCode());
            assertEquals(401, ex.getStatus());
            assertThrows(IdentityException.class, () -> guard
                    .requireStepUpPolicyChange("default", request));
            assertEquals(false,
                    guard.status("default", "deploy", request)
                            .get("satisfied"));
        }
    }
}
