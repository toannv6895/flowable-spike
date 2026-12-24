package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.identity.admin.IdentityProviderSettings;
import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.IdentityService;
import com.example.spike.identity.directory.DirectoryCache;
import com.example.spike.identity.directory.DirectoryException;
import com.example.spike.identity.directory.DirectoryHttp;
import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.IdentityDirectoryProvider;
import com.example.spike.identity.directory.LocalConfigDirectoryProvider;
import com.example.spike.identity.directory.TenantDirectoryResolver;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.web.api.HttpTransport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-tenant directory isolation: a tenant naming an external
 * directory type without its own connection config must never
 * receive the global directory; two tenants with their own Keycloak
 * realms read only their own users, with tenant-bound secrets.
 */
class TenantDirectoryIsolationTest {

    private final List<SecretContext> secretContexts = new ArrayList<>();

    private SecretResolver secrets() {
        return (context, ref) -> {
            secretContexts.add(context);
            return "resolved-secret";
        };
    }

    private HttpTransport keycloakTransport() {
        return (method, url, headers, body) -> {
            if (url.contains("/protocol/openid-connect/token")) {
                return new HttpTransport.Response(200,
                        "{\"access_token\":\"tok\",\"expires_in\":3600}");
            }
            if (url.contains("/admin/realms/realm-a/users")) {
                return new HttpTransport.Response(200,
                        "[{\"id\":\"a1\",\"username\":\"alice\","
                        + "\"email\":\"alice@a.example\",\"enabled\":true},"
                        + "{\"id\":\"a2\",\"username\":\"shared\","
                        + "\"email\":\"shared@a.example\",\"enabled\":true}]");
            }
            if (url.contains("/admin/realms/realm-b/users")) {
                return new HttpTransport.Response(200,
                        "[{\"id\":\"b1\",\"username\":\"bob\","
                        + "\"email\":\"bob@b.example\",\"enabled\":true},"
                        + "{\"id\":\"b2\",\"username\":\"shared\","
                        + "\"email\":\"shared@b.example\",\"enabled\":true}]");
            }
            if (url.contains("/roles") || url.contains("/groups")) {
                return new HttpTransport.Response(200, "[]");
            }
            return new HttpTransport.Response(404, "{}");
        };
    }

    private IdentityProviderSettings settings(String directoryType,
            String realm) {
        return new IdentityProviderSettings("oidc", "keycloak",
                "https://kc.example/realms/" + realm, null, null, null,
                null, null, null, null, null, "app", "secret://app",
                "https://app.example/callback", null, "openid", null,
                null, null, null, null, null, null, false, null, null,
                directoryType,
                realm == null ? null : "https://kc.example",
                realm, null,
                realm == null ? null : "directory-reader",
                realm == null ? null : "secret://dir-secret",
                null, null, null, null, null, null, null);
    }

    private TenantDirectoryResolver resolver(
            Map<String, IdentityProviderSettings> byTenant) {
        DirectoryProperties global = new DirectoryProperties();
        global.setType(DirectoryProperties.TYPE_KEYCLOAK);
        global.setTenantId("default");
        global.getKeycloak().setBaseUrl("https://kc.example");
        global.getKeycloak().setRealm("realm-a");
        global.getKeycloak().setClientId("directory-reader");
        global.getKeycloak().setClientSecretRef("secret://global-dir");

        TenantProviderRegistry registry = mock(TenantProviderRegistry.class);
        when(registry.forTenant(anyString())).thenAnswer(inv -> {
            String tenant = inv.getArgument(0);
            IdentityProviderSettings s = byTenant.get(tenant);
            return s == null ? Optional.empty()
                    : Optional.of(new TenantProviderRegistry.TenantProvider(
                            tenant, s, s.toOidc(new IdentityProperties.Oidc()),
                            "db"));
        });
        @SuppressWarnings("unchecked")
        ObjectProvider<TenantProviderRegistry> registryProvider =
                mock(ObjectProvider.class);
        when(registryProvider.getIfAvailable()).thenReturn(registry);
        HttpTransport transport = keycloakTransport();
        DirectoryHttp http = new DirectoryHttp(transport, secrets(),
                IdentityStubEgress.guard("kc.example"));
        IdentityDirectoryProvider globalSingleton =
                new IdentityDirectoryProvider() {
                    public String source() {
                        return DirectoryProperties.TYPE_KEYCLOAK;
                    }
                    public List<DirectoryUser> listUsers(String t) {
                        return List.of(new DirectoryUser("global-user",
                                "g1", "Global", null, null, null, true,
                                null, List.of(), t));
                    }
                    public List<DirectoryGroup> listGroups(String t) {
                        return List.of();
                    }
                };
        return new TenantDirectoryResolver(global,
                List.of(globalSingleton), registryProvider, http, transport,
                secrets(), IdentityStubEgress.guard("kc.example"), null);
    }

    @Test
    void tenantWithoutOwnDirectoryConfigIsRefusedNotServedGlobal() {
        TenantDirectoryResolver resolver = resolver(Map.of(
                "tenant-b", settings("keycloak", null)));
        DirectoryException e = assertThrows(DirectoryException.class,
                () -> resolver.resolve("tenant-b"));
        assertTrue(e.getMessage().contains("refusing to serve"));
        // Global tenant still resolves to the global directory.
        var global = resolver.resolve("default");
        assertFalse(global.tenantConfigured());
        assertEquals("global-user",
                global.provider().listUsers("default").get(0).id());
        // Tenant with no provider config at all reads local, not global.
        assertTrue(resolver.resolve("tenant-c").isLocal());
    }

    @Test
    void twoTenantsReadOnlyTheirOwnRealmUsers() {
        TenantDirectoryResolver resolver = resolver(Map.of(
                "tenant-a", settings("keycloak", "realm-a"),
                "tenant-b", settings("keycloak", "realm-b")));
        var a = resolver.resolve("tenant-a");
        var b = resolver.resolve("tenant-b");
        assertTrue(a.tenantConfigured() && b.tenantConfigured());
        List<DirectoryUser> usersA = a.provider().listUsers("tenant-a");
        List<DirectoryUser> usersB = b.provider().listUsers("tenant-b");
        assertEquals(List.of("alice", "shared"),
                usersA.stream().map(DirectoryUser::id).toList());
        assertEquals(List.of("bob", "shared"),
                usersB.stream().map(DirectoryUser::id).toList());
        assertEquals("shared@a.example", usersA.get(1).email());
        assertEquals("shared@b.example", usersB.get(1).email());
        assertTrue(usersA.stream()
                .allMatch(u -> "tenant-a".equals(u.tenantId())));
        assertTrue(usersB.stream()
                .allMatch(u -> "tenant-b".equals(u.tenantId())));
        // Directory secrets resolved tenant-bound, exact destination.
        assertFalse(secretContexts.isEmpty());
        assertTrue(secretContexts.stream().allMatch(c ->
                c.origin() == SecretContext.Origin.TENANT_AUTHORED
                && c.purpose()
                        == SecretContext.Purpose.IDENTITY_DIRECTORY
                && c.destination() != null
                && "kc.example".equals(c.destination().host())));
        assertEquals(List.of("tenant-a", "tenant-b"),
                secretContexts.stream().map(SecretContext::tenantId)
                        .distinct().toList());
    }

    @Test
    void pickerFailsClosedForMisconfiguredTenant() {
        TenantDirectoryResolver resolver = resolver(Map.of(
                "tenant-b", settings("keycloak", null)));
        DirectoryProperties props = new DirectoryProperties();
        props.setType(DirectoryProperties.TYPE_KEYCLOAK);
        LocalConfigDirectoryProvider local =
                new LocalConfigDirectoryProvider(new IdentityProperties());
        IdentityService service = new IdentityService(props, List.of(),
                local, new DirectoryCache(props),
                mock(com.example.spike.identity.sync
                        .CanonicalGroupRepository.class),
                mock(com.example.spike.identity.sync
                        .CanonicalMembershipService.class));
        service.setDirectoryResolver(resolver);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>)
                service.users("tenant-b").get("items");
        assertEquals(List.of(), items);
    }

    @Test
    void ldapPerTenantConfigIsNotModelledAndFailsClosed() {
        assertFalse(TenantDirectoryResolver.hasTenantConfig("ldap",
                settings("ldap", "realm-a")));
        assertTrue(TenantDirectoryResolver.hasTenantConfig("keycloak",
                settings("keycloak", "realm-a")));
        assertFalse(TenantDirectoryResolver.hasTenantConfig("keycloak",
                settings("keycloak", null)));
    }

    @Test
    void storedSettingsJsonWithoutDirectoryFieldsStillReads() {
        String oldJson = "{\"mode\":\"oidc\",\"preset\":\"keycloak\","
                + "\"opaqueTokenIntrospection\":false,"
                + "\"directoryType\":\"keycloak\"}";
        IdentityProviderSettings s = new ObjectMapper().readValue(oldJson,
                IdentityProviderSettings.class);
        assertEquals("keycloak", s.directoryType());
        assertEquals(null, s.directoryBaseUrl());
        assertEquals(null, s.directoryRealm());
    }
}
