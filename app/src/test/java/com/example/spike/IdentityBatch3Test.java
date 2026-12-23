package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.example.spike.identity.admin.IdentityProviderConfigEntity;
import com.example.spike.identity.admin.IdentityProviderConfigRepository;
import com.example.spike.identity.admin.IdentityProviderSettings;
import com.example.spike.identity.admin.TenantProviderRegistry;
import com.example.spike.identity.application.EntraOverageService;
import com.example.spike.identity.application.IdentityClaimMapper;
import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.directory.DirectoryCache;
import com.example.spike.identity.directory.DirectoryHttp;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.EntraGraphDirectoryProvider;
import com.example.spike.identity.directory.KeycloakDirectoryProvider;
import com.example.spike.identity.directory.LdapDirectoryProvider;
import com.example.spike.identity.directory.LdapSearchClient;
import com.example.spike.identity.directory.OktaDirectoryProvider;
import com.example.spike.identity.directory.ScimManagedDirectoryProvider;
import com.example.spike.identity.directory.Wso2ScimDirectoryProvider;
import com.example.spike.identity.directory.scim.ScimController;
import com.example.spike.identity.directory.scim.ScimGroup;
import com.example.spike.identity.directory.scim.ScimGroupRepository;
import com.example.spike.identity.directory.scim.ScimService;
import com.example.spike.identity.mapping.GroupMapping;
import com.example.spike.identity.mapping.GroupMappingRepository;
import com.example.spike.identity.mapping.GroupMappingService;
import com.example.spike.identity.sync.CanonicalMembershipService;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

/**
 * Batch3 fake-seam matrix: Entra overage/mapping/delta/batch, per-tenant
 * provider discovery, vendor delta (LDAP USN, WSO2 lastModified,
 * Keycloak admin-events, Okta system log), SCIM depth. Real IdPs are
 * BLOCKED without credentials (docs/identity-real-idp-matrix.md).
 */
class IdentityBatch3Test {
    private final ObjectMapper mapper = new ObjectMapper();

    private DirectoryHttp http(HttpTransport transport) {
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString())).thenReturn("test-secret");
        return new DirectoryHttp(transport, new SecretResolverImpl(env),
                IdentityStubEgress.guard("login.microsoftonline.com",
                        "graph.microsoft.com", "graph", "kc.example",
                        "wso2"));
    }

    private <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<>() {
            public T getObject() { return value; }
            public T getObject(Object... args) { return value; }
            public T getIfAvailable() { return value; }
            public T getIfUnique() { return value; }
        };
    }

    private DirectoryProperties entraProps() {
        DirectoryProperties props = new DirectoryProperties();
        props.getEntra().setTenantId("tenant-guid");
        props.getEntra().setClientId("client");
        props.getEntra().setClientSecretRef("secret://entra");
        return props;
    }

    @Test
    void entraDuplicateDisplayNameCanonicalKeyAndManagerBatch() {
        AtomicInteger batchCalls = new AtomicInteger();
        AtomicInteger managerGets = new AtomicInteger();
        HttpTransport transport = (method, url, headers, body) -> {
            if (url.contains("login.microsoftonline.com")) {
                return ok("{\"access_token\":\"tok\",\"expires_in\":3600}");
            }
            if (url.contains("/$batch")) {
                batchCalls.incrementAndGet();
                return ok("{\"responses\":["
                        + "{\"id\":\"0\",\"status\":200,\"body\":{\"id\":\"u2\"}},"
                        + "{\"id\":\"1\",\"status\":404,\"body\":{}}]}");
            }
            if (url.contains("/manager")) {
                managerGets.incrementAndGet();
                return ok("{}");
            }
            if (url.contains("/groups?")) {
                return ok("{\"value\":["
                        + "{\"id\":\"aaaa1111-0000\",\"displayName\":\"approvers\"},"
                        + "{\"id\":\"bbbb2222-0000\",\"displayName\":\"approvers\"}]}");
            }
            if (url.contains("transitiveMembers")) {
                return ok(url.contains("aaaa1111")
                        ? "{\"value\":[{\"id\":\"u1\",\"userPrincipalName\":\"an@corp\"}]}"
                        : "{\"value\":[{\"id\":\"u2\",\"userPrincipalName\":\"boss@corp\"}]}");
            }
            if (url.contains("/users?")) {
                return ok("{\"value\":["
                        + "{\"id\":\"u1\",\"userPrincipalName\":\"an@corp\",\"displayName\":\"An\",\"accountEnabled\":true},"
                        + "{\"id\":\"u2\",\"userPrincipalName\":\"boss@corp\",\"displayName\":\"Boss\",\"accountEnabled\":true}]}");
            }
            return new HttpTransport.Response(404, "{}");
        };
        var provider = new EntraGraphDirectoryProvider(entraProps(), http(transport));
        var groups = provider.listGroups("default");
        assertEquals(List.of("approvers#aaaa1111", "approvers#bbbb2222"),
                groups.stream().map(g -> g.id()).sorted().toList());
        var users = provider.listUsers("default");
        assertEquals("u2", users.get(0).managerExternalId());
        assertEquals(List.of("approvers#aaaa1111"), users.get(0).groups());
        assertEquals(1, batchCalls.get(), "manager via one $batch call");
        assertEquals(0, managerGets.get(), "no N+1 manager GETs");
    }

    @Test
    void entraDeltaInitialIncrementalRemovedAnd410Fallback() {
        AtomicInteger deltaRound = new AtomicInteger();
        HttpTransport transport = (method, url, headers, body) -> {
            if (url.contains("login.microsoftonline.com")) {
                return ok("{\"access_token\":\"tok\",\"expires_in\":3600}");
            }
            if (url.contains("/$batch")) {
                return ok("{\"responses\":[]}");
            }
            if (url.contains("transitiveMembers")) {
                return ok("{\"value\":[{\"id\":\"u1\",\"userPrincipalName\":\"an@corp\"}]}");
            }
            if (url.contains("delta-users-2")) {
                return ok("{\"value\":[{\"id\":\"u9\",\"@removed\":{\"reason\":\"deleted\"}},"
                        + "{\"id\":\"u1\",\"userPrincipalName\":\"an@corp\",\"displayName\":\"An2\",\"accountEnabled\":true}],"
                        + "\"@odata.deltaLink\":\"https://graph/delta-users-3\"}");
            }
            if (url.contains("delta-groups-2")) {
                return ok("{\"value\":[{\"id\":\"g9\",\"@removed\":{\"reason\":\"deleted\"}}],"
                        + "\"@odata.deltaLink\":\"https://graph/delta-groups-3\"}");
            }
            if (url.contains("delta-expired")) {
                return new HttpTransport.Response(410, "{}");
            }
            if (url.contains("/users/delta")) {
                deltaRound.incrementAndGet();
                return ok("{\"value\":[{\"id\":\"u1\",\"userPrincipalName\":\"an@corp\",\"displayName\":\"An\",\"accountEnabled\":true}],"
                        + "\"@odata.deltaLink\":\"https://graph/delta-users-2\"}");
            }
            if (url.contains("/groups/delta")) {
                return ok("{\"value\":[{\"id\":\"g1\",\"displayName\":\"approvers\"}],"
                        + "\"@odata.deltaLink\":\"https://graph/delta-groups-2\"}");
            }
            return new HttpTransport.Response(404, "{}");
        };
        var provider = new EntraGraphDirectoryProvider(entraProps(), http(transport));
        var initial = provider.snapshot("default", null, false);
        assertTrue(initial.complete());
        assertEquals(1, initial.users().size());
        assertTrue(initial.watermark().contains("delta-users-2"));

        var incremental = provider.snapshot("default", initial.watermark(), false);
        assertFalse(incremental.complete());
        assertEquals(List.of("u9"), incremental.deletedUserExternalIds());
        assertEquals(List.of("g9"), incremental.deletedGroupExternalIds());
        assertEquals("An2", incremental.users().get(0).displayName());
        assertTrue(incremental.watermark().contains("delta-users-3"));

        String expired = "{\"users\":\"https://graph/delta-expired\","
                + "\"groups\":\"https://graph/delta-groups-2\"}";
        var fallback = provider.snapshot("default", expired, false);
        assertTrue(fallback.complete(), "410 delta expiry falls back to full");
        assertEquals(1, fallback.users().size());
    }

    @Test
    void entraOverageResolvesCanonicalPlusGraph() {
        HttpTransport transport = (method, url, headers, body) -> {
            if (url.contains("login.microsoftonline.com")) {
                return ok("{\"access_token\":\"tok\",\"expires_in\":3600}");
            }
            if (url.contains("transitiveMemberOf")) {
                assertTrue(url.contains("oid-123"), url);
                return ok("{\"value\":[{\"id\":\"g1\",\"displayName\":\"approvers\"},"
                        + "{\"id\":\"g2\",\"displayName\":\"admin\"}]}");
            }
            return new HttpTransport.Response(404, "{}");
        };
        DirectoryProperties props = entraProps();
        var entra = new EntraGraphDirectoryProvider(props, http(transport));
        CanonicalMembershipService membership = mock(CanonicalMembershipService.class);
        when(membership.authoritiesForUser("default", "an@corp"))
                .thenReturn(Set.of("synced-group"));
        var overage = new EntraOverageService(entra, membership, props);
        IdentityProperties identityProps = new IdentityProperties();
        identityProps.getOidc().setPreset("entra");
        identityProps.getOidc().setDefaultTenant("default");
        var claimMapper = new IdentityClaimMapper(identityProps,
                providerOf(null), providerOf(overage));
        var mapped = claimMapper.map(Map.of(
                "sub", "sub-1", "oid", "oid-123",
                "preferred_username", "an@corp", "tid", "tenant-guid",
                "_claim_names", Map.of("groups", "src1"),
                "_claim_sources", Map.of("src1",
                        Map.of("endpoint", "https://graph.microsoft.com/v1.0/users/oid-123/getMemberObjects"))));
        assertFalse(mapped.groupsOverage(), "overage resolved");
        // Unmapped Entra tid falls back to the configured default
        // tenant, so canonical membership (synced under "default")
        // is found instead of a GUID-named tenant.
        assertEquals("default", mapped.tenant());
        assertTrue(mapped.groups().containsAll(
                List.of("approvers", "admin", "synced-group")), mapped.groups().toString());
        assertEquals("oid-123", mapped.oid());
    }

    @Test
    void entraMultiTenantIssuerKeepsUnmappedTidIsolated() {
        // common/organizations endpoints accept any Entra org: an
        // unmapped tid must not collapse into the default tenant.
        for (String issuer : List.of(
                "https://login.microsoftonline.com/common/v2.0",
                "https://login.microsoftonline.com/organizations/v2.0",
                "https://login.microsoftonline.com/consumers/v2.0")) {
            IdentityProperties identityProps = new IdentityProperties();
            identityProps.getOidc().setPreset("entra");
            identityProps.getOidc().setDefaultTenant("default");
            identityProps.getOidc().setIssuerUri(issuer);
            var claimMapper = new IdentityClaimMapper(identityProps,
                    providerOf(null), providerOf(null));
            var mapped = claimMapper.map(Map.of(
                    "sub", "sub-1", "oid", "oid-9",
                    "preferred_username", "x@other.example",
                    "tid", "other-org-guid"));
            assertEquals("other-org-guid", mapped.tenant(), issuer);
        }
    }

    @Test
    void groupMappingAutoCreateCollisionRenameAndDisable() {
        List<GroupMapping> store = new ArrayList<>();
        GroupMappingRepository repo = mock(GroupMappingRepository.class);
        AtomicLong ids = new AtomicLong();
        when(repo.save(any(GroupMapping.class))).thenAnswer(inv -> {
            GroupMapping row = inv.getArgument(0);
            if (row.getId() == null) {
                IdentityDirectoryTest.setId(row, ids.incrementAndGet());
            }
            if (!store.contains(row)) {
                store.add(row);
            }
            return row;
        });
        when(repo.findByTenantIdAndSource(anyString(), anyString())).thenAnswer(inv ->
                store.stream().filter(r -> r.getTenantId().equals(inv.getArgument(0))
                        && r.getSource().equals(inv.getArgument(1))).toList());
        when(repo.findByTenantIdAndSourceAndExternalId(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> store.stream().filter(r ->
                        r.getTenantId().equals(inv.getArgument(0))
                                && r.getSource().equals(inv.getArgument(1))
                                && r.getExternalId().equals(inv.getArgument(2))).findFirst());
        when(repo.findBySourceAndExternalId(anyString(), anyString())).thenAnswer(inv ->
                store.stream().filter(r -> r.getSource().equals(inv.getArgument(0))
                        && r.getExternalId().equals(inv.getArgument(1))).toList());
        var service = new GroupMappingService(repo);
        var keys = service.resolveBatch("default", "microsoft-graph", List.of(
                new GroupMappingService.GroupRef("aaaa1111-x", "approvers"),
                new GroupMappingService.GroupRef("bbbb2222-x", "approvers"),
                new GroupMappingService.GroupRef("cccc3333-x", "admin")));
        assertEquals("approvers#aaaa1111", keys.get("aaaa1111-x"));
        assertEquals("approvers#bbbb2222", keys.get("bbbb2222-x"));
        assertEquals("admin", keys.get("cccc3333-x"));
        // Rename keeps the key; displayName updates.
        var renamed = service.resolveBatch("default", "microsoft-graph", List.of(
                new GroupMappingService.GroupRef("cccc3333-x", "administrators")));
        assertEquals("admin", renamed.get("cccc3333-x"));
        // Admin edit + disable.
        service.upsert("default", "microsoft-graph", "cccc3333-x",
                "super-admin", "administrators", true, "root");
        assertEquals(Optional.of("super-admin"),
                service.lookup("default", "microsoft-graph", "cccc3333-x"));
        service.upsert("default", "microsoft-graph", "cccc3333-x",
                "super-admin", "administrators", false, "root");
        assertEquals(Optional.empty(),
                service.lookup("default", "microsoft-graph", "cccc3333-x"));
    }

    @Test
    void tenantDiscoveryByEmailDomainOrgHandleAndIssuer() throws Exception {
        IdentityProperties props = new IdentityProperties();
        props.setMode("oidc");
        props.getOidc().setIssuerUri("https://idp.default.example");
        props.getOidc().setClientId("default-client");
        var settings = new IdentityProviderSettings("oidc", "okta",
                "https://acme.okta.example", null, null, null, null, null,
                null, null, null, "acme-client", "secret://acme", "https://app/cb",
                null, null, null, null, null, null, null, null, "acme", false,
                "acme.com, acme.vn", "acme-org", "okta");
        IdentityProviderConfigEntity entity = new IdentityProviderConfigEntity();
        entity.setTenantId("acme");
        entity.setActiveJson(mapper.writeValueAsString(settings));
        IdentityProviderConfigRepository repo =
                mock(IdentityProviderConfigRepository.class);
        when(repo.findAll()).thenReturn(List.of(entity));
        var registry = new TenantProviderRegistry(props, repo);
        registry.reload();
        assertEquals("acme", registry.discover("an@acme.com").orElseThrow().tenantId());
        assertEquals("acme", registry.discover("acme-org").orElseThrow().tenantId());
        assertEquals("acme", registry.discover("acme").orElseThrow().tenantId());
        assertEquals("default", registry.discover(null).orElseThrow().tenantId());
        assertTrue(registry.discover("an@unknown.example").isEmpty());
        assertEquals("acme", registry.forIssuer("https://acme.okta.example/")
                .orElseThrow().tenantId());
        assertEquals("okta", registry.directoryTypeFor("acme"));
        assertTrue(registry.hasMultipleProviders());
    }

    @Test
    void ldapUsnIncrementalFilter() {
        DirectoryProperties props = new DirectoryProperties();
        props.getLdap().setUserBaseDn("ou=people,dc=corp");
        props.getLdap().setGroupBaseDn("ou=groups,dc=corp");
        List<String> filters = new ArrayList<>();
        LdapSearchClient fake = (baseDn, filter, attrs) -> {
            filters.add(filter);
            if (baseDn.contains("people")) {
                return List.of(new LdapSearchClient.LdapEntry(
                        "uid=an,ou=people,dc=corp", Map.of(
                                "sAMAccountName", List.of("an"),
                                "displayName", List.of("An"),
                                "uSNChanged", List.of("1500"))));
            }
            return List.of(new LdapSearchClient.LdapEntry(
                    "cn=approvers,ou=groups,dc=corp", Map.of(
                            "cn", List.of("approvers"),
                            "member", List.of("uid=an,ou=people,dc=corp"),
                            "uSNChanged", List.of("1600"))));
        };
        var provider = new LdapDirectoryProvider(props, fake);
        var snapshot = provider.snapshot("default", "1000", false);
        assertFalse(snapshot.complete());
        assertEquals("1600", snapshot.watermark());
        assertTrue(filters.stream().anyMatch(f -> f.contains("(uSNChanged>=1000)")),
                filters.toString());
        assertEquals(1, snapshot.users().size());
        assertEquals(1, snapshot.groups().size());
    }

    @Test
    void wso2DeltaFilterAnd400Fallback() {
        DirectoryProperties props = new DirectoryProperties();
        props.getWso2().setBaseUrl("https://wso2:9443/t/acme/scim2");
        props.getWso2().setBearerTokenRef("secret://wso2");
        List<String> urls = new ArrayList<>();
        HttpTransport transport = (method, url, headers, body) -> {
            urls.add(url);
            if (url.contains("filter=")) {
                return ok("{\"totalResults\":1,\"Resources\":[{"
                        + "\"id\":\"w1\",\"userName\":\"DEFAULT/an\",\"displayName\":\"An\"}]}");
            }
            return ok("{\"totalResults\":0,\"Resources\":[]}");
        };
        var provider = new Wso2ScimDirectoryProvider(props, http(transport));
        var snapshot = provider.snapshot("acme", "2026-12-17T00:00:00Z", false);
        assertFalse(snapshot.complete());
        assertEquals("an", snapshot.users().get(0).id());
        assertTrue(urls.stream().anyMatch(u -> u.contains("meta.lastModified")),
                urls.toString());

        HttpTransport rejecting = (method, url, headers, body) ->
                url.contains("filter=")
                        ? new HttpTransport.Response(400, "{}")
                        : ok("{\"totalResults\":0,\"Resources\":[]}");
        var fallback = new Wso2ScimDirectoryProvider(props, http(rejecting))
                .snapshot("acme", "2026-12-17T00:00:00Z", false);
        assertTrue(fallback.complete(), "unsupported filter falls back to full");
    }

    @Test
    void keycloakAdminEventsIncremental() {
        DirectoryProperties props = new DirectoryProperties();
        props.getKeycloak().setBaseUrl("https://kc.example");
        props.getKeycloak().setRealm("acme");
        props.getKeycloak().setClientId("reader");
        props.getKeycloak().setClientSecretRef("secret://kc");
        HttpTransport transport = (method, url, headers, body) -> {
            if (url.contains("/protocol/openid-connect/token")) {
                return ok("{\"access_token\":\"tok\",\"expires_in\":3600}");
            }
            if (url.contains("/admin-events")) {
                return ok("[{\"resourceType\":\"USER\",\"operationType\":\"UPDATE\",\"resourcePath\":\"users/u1\"},"
                        + "{\"resourceType\":\"USER\",\"operationType\":\"DELETE\",\"resourcePath\":\"users/u9\"},"
                        + "{\"resourceType\":\"GROUP\",\"operationType\":\"UPDATE\",\"resourcePath\":\"groups/g1\"}]");
            }
            if (url.contains("/users/u1/role-mappings")) {
                return ok("[{\"name\":\"viewer\"}]");
            }
            if (url.contains("/users/u1/groups")) {
                return ok("[{\"name\":\"approvers\"}]");
            }
            if (url.contains("/users/u1")) {
                return ok("{\"id\":\"u1\",\"username\":\"an\",\"enabled\":true}");
            }
            if (url.contains("/groups/g1/members")) {
                return ok("[{\"username\":\"an\"}]");
            }
            if (url.contains("/groups/g1")) {
                return ok("{\"id\":\"g1\",\"name\":\"approvers\"}");
            }
            return new HttpTransport.Response(404, "{}");
        };
        var provider = new KeycloakDirectoryProvider(props, http(transport), transport);
        var snapshot = provider.snapshot("acme", "1000", false);
        assertFalse(snapshot.complete());
        assertEquals(List.of("u9"), snapshot.deletedUserExternalIds());
        assertEquals("an", snapshot.users().get(0).id());
        assertEquals(List.of("viewer"), snapshot.users().get(0).roles());
        assertEquals(List.of("an"), snapshot.groups().get(0).memberIds());
    }

    @Test
    void oktaSystemLogIncremental() {
        DirectoryProperties props = new DirectoryProperties();
        props.getOkta().setBaseUrl("https://acme.okta.example");
        props.getOkta().setApiTokenRef("secret://okta");
        HttpTransport transport = (method, url, headers, body) -> {
            if (url.contains("/api/v1/logs")) {
                return ok("[{\"eventType\":\"user.lifecycle.update_profile\","
                        + "\"target\":[{\"id\":\"u1\",\"type\":\"User\"}]},"
                        + "{\"eventType\":\"user.lifecycle.delete\","
                        + "\"target\":[{\"id\":\"u9\",\"type\":\"User\"}]},"
                        + "{\"eventType\":\"group.user_membership.add\","
                        + "\"target\":[{\"id\":\"g1\",\"type\":\"UserGroup\"}]}]");
            }
            if (url.contains("/api/v1/groups/g1/users")) {
                return ok("[{\"id\":\"u1\",\"profile\":{\"login\":\"an@corp\"}}]");
            }
            if (url.contains("/api/v1/groups/g1")) {
                return ok("{\"id\":\"g1\",\"profile\":{\"name\":\"approvers\"}}");
            }
            if (url.contains("/api/v1/users/u1")) {
                return ok("{\"id\":\"u1\",\"status\":\"ACTIVE\","
                        + "\"profile\":{\"login\":\"an@corp\",\"email\":\"an@corp\"}}");
            }
            return new HttpTransport.Response(404, "{}");
        };
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString())).thenReturn("ssws-token");
        var provider = new OktaDirectoryProvider(props, transport,
                new SecretResolverImpl(env),
                IdentityStubEgress.guard("acme.okta.example"));
        var snapshot = provider.snapshot("acme", "2026-12-17T00:00:00Z", false);
        assertFalse(snapshot.complete());
        assertEquals(List.of("u9"), snapshot.deletedUserExternalIds());
        assertEquals("an@corp", snapshot.users().get(0).id());
        assertEquals(List.of("approvers"), snapshot.users().get(0).groups());
    }

    // ------------------------------------------------------------ SCIM depth

    private ScimService scimService(DirectoryProperties props,
                                    List<UserProfile> userStore,
                                    List<ScimGroup> groupStore) {
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString())).thenReturn("token-default");
        when(env.getProperty("sr.secrets.scim-token")).thenReturn("token-default");
        when(env.getProperty("sr.secrets.scim-acme")).thenReturn("token-acme");
        DirectoryHttp http = new DirectoryHttp(
                (m, u, h, b) -> { throw new UnsupportedOperationException(); },
                new SecretResolverImpl(env));
        var profileRepo = IdentityDirectoryTest.inMemoryProfiles(userStore);
        ScimGroupRepository groupRepo = mock(ScimGroupRepository.class);
        AtomicLong ids = new AtomicLong(200);
        when(groupRepo.save(any(ScimGroup.class))).thenAnswer(inv -> {
            ScimGroup group = inv.getArgument(0);
            if (group.getId() == null) {
                IdentityDirectoryTest.setId(group, ids.incrementAndGet());
            }
            if (!groupStore.contains(group)) {
                groupStore.add(group);
            }
            return group;
        });
        when(groupRepo.findByTenantIdOrderByDisplayNameAsc(anyString())).thenAnswer(inv ->
                groupStore.stream().filter(g -> g.getTenantId().equals(inv.getArgument(0))).toList());
        when(groupRepo.findByTenantIdAndId(anyString(), any())).thenAnswer(inv ->
                groupStore.stream().filter(g -> g.getTenantId().equals(inv.getArgument(0))
                        && java.util.Objects.equals(g.getId(), inv.getArgument(1))).findFirst());
        when(groupRepo.findByTenantIdAndDisplayName(anyString(), anyString())).thenAnswer(inv ->
                groupStore.stream().filter(g -> g.getTenantId().equals(inv.getArgument(0))
                        && g.getDisplayName().equals(inv.getArgument(1))).findFirst());
        when(groupRepo.findByTenantIdAndExternalId(anyString(), anyString())).thenAnswer(inv ->
                groupStore.stream().filter(g -> g.getTenantId().equals(inv.getArgument(0))
                        && java.util.Objects.equals(g.getExternalId(), inv.getArgument(1))).findFirst());
        org.mockito.Mockito.doAnswer(inv -> {
            groupStore.remove(inv.getArgument(0));
            return null;
        }).when(groupRepo).delete(any(ScimGroup.class));
        var profileSync = new com.example.spike.org.application.OrgProfileSyncAdapter(profileRepo, mock(com.example.spike.org.infrastructure.persistence.OrgUnitRepository.class), mock(com.example.spike.org.infrastructure.persistence.DelegateRuleRepository.class), mock(com.example.spike.org.infrastructure.persistence.UserPositionRepository.class));
        return new ScimService(props, http, profileSync, groupRepo,
                new DirectoryCache(props),
                new ScimManagedDirectoryProvider(profileSync, groupRepo),
                providerOf(null));
    }

    @Test
    void scimFilterSortProjectionEtagBulkAndExtension() throws Exception {
        DirectoryProperties props = new DirectoryProperties();
        props.getScim().setEnabled(true);
        props.getScim().setProvisionerTokenRef("secret://scim-token");
        List<UserProfile> userStore = new ArrayList<>();
        List<ScimGroup> groupStore = new ArrayList<>();
        ScimService service = scimService(props, userStore, groupStore);
        service.authorize("Bearer token-default");
        service.createUser(mapper.readTree(
                "{\"userName\":\"DEFAULT/an\",\"displayName\":\"An\",\"title\":\"Dev\","
                        + "\"emails\":[{\"value\":\"an@corp\",\"type\":\"work\",\"primary\":true}],"
                        + "\"urn:scim:wso2:schema\":{\"employeeId\":\"E1\"}}"));
        service.createUser(mapper.readTree(
                "{\"userName\":\"boss\",\"displayName\":\"Boss\",\"title\":\"Lead\",\"active\":false}"));
        service.createGroup(mapper.readTree(
                "{\"displayName\":\"approvers\",\"members\":[{\"value\":\"an\",\"display\":\"an\"}]}"));

        // or / not / complex value filter
        assertEquals(2, service.listUsers(
                "title eq \"Dev\" or title eq \"Lead\"", 1, 10).get("totalResults"));
        assertEquals(1, service.listUsers(
                "not (active eq false)", 1, 10).get("totalResults"));
        assertEquals(1, service.listUsers(
                "emails[type eq \"work\" and value co \"@corp\"]", 1, 10)
                .get("totalResults"));
        assertEquals(1, service.listGroups(
                "members[value eq \"an\"]", 1, 10).get("totalResults"));
        // WSO2 extension round-trip + domain strip
        var an = service.getUser("an");
        assertEquals("an", an.get("userName"));
        assertTrue(String.valueOf(an.get("urn:scim:wso2:schema")).contains("E1"));
        // sort + projection
        var sorted = service.listUsers(null, 1, 10, "displayName", "descending",
                "userName", null);
        List<?> resources = (List<?>) sorted.get("Resources");
        assertEquals("boss", ((Map<?, ?>) resources.get(0)).get("userName"));
        assertFalse(((Map<?, ?>) resources.get(0)).containsKey("title"));
        var excluded = service.getUser("an", null, "title,emails");
        assertFalse(excluded.containsKey("title"));
        assertTrue(excluded.containsKey("id"));
        // Projected GET: header ETag must equal meta.version (full
        // resource), otherwise If-Match with the header value 412s.
        var projected = new ScimController(service).getUser(
                "Bearer token-default", null, "userName", null, "an");
        assertEquals(((Map<?, ?>) projected.getBody().get("meta")).get("version"),
                projected.getHeaders().getFirst("ETag"));
        // ETag / If-Match
        String etag = service.etag(an);
        var stale = assertThrows(ScimService.ScimException.class, () ->
                service.patchUser("an", mapper.readTree(
                        "{\"Operations\":[{\"op\":\"replace\",\"path\":\"title\",\"value\":\"Senior\"}]}"),
                        "W/\"stale\""));
        assertEquals(412, stale.status());
        var patched = service.patchUser("an", mapper.readTree(
                "{\"Operations\":[{\"op\":\"replace\",\"path\":\"title\",\"value\":\"Senior\"}]}"),
                etag);
        assertEquals("Senior", patched.get("title"));
        assertFalse(etag.equals(service.etag(patched)));
        // Bulk with bulkId reference + failOnErrors
        var bulk = service.bulk(mapper.readTree(
                "{\"failOnErrors\":1,\"Operations\":["
                        + "{\"method\":\"POST\",\"path\":\"/Users\",\"bulkId\":\"u1\","
                        + "\"data\":{\"userName\":\"lan\",\"displayName\":\"Lan\"}},"
                        + "{\"method\":\"POST\",\"path\":\"/Groups\",\"bulkId\":\"g1\","
                        + "\"data\":{\"displayName\":\"reviewers\","
                        + "\"members\":[{\"value\":\"bulkId:u1\",\"display\":\"lan\"}]}},"
                        + "{\"method\":\"DELETE\",\"path\":\"/Users/missing\"},"
                        + "{\"method\":\"POST\",\"path\":\"/Users\","
                        + "\"data\":{\"userName\":\"never\"}}]}"));
        List<?> operations = (List<?>) bulk.get("Operations");
        assertEquals(3, operations.size(), "failOnErrors stops bulk");
        assertEquals("201", ((Map<?, ?>) operations.get(0)).get("status"));
        assertEquals("404", ((Map<?, ?>) operations.get(2)).get("status"));
        assertTrue(groupStore.stream().anyMatch(g ->
                g.getDisplayName().equals("reviewers")
                        && g.getMemberUserIds().contains("lan")));
        // .search
        var search = service.search(true, mapper.readTree(
                "{\"filter\":\"title eq \\\"Senior\\\"\",\"startIndex\":1,\"count\":10}"));
        assertEquals(1, search.get("totalResults"));
    }

    @Test
    void scimMultiProvisionerTenantIsolation() throws Exception {
        DirectoryProperties props = new DirectoryProperties();
        props.getScim().setEnabled(true);
        props.getScim().setProvisionerTokenRef("secret://scim-token");
        props.getScim().setProvisioners(List.of(
                new DirectoryProperties.Scim.Provisioner(
                        "acme-idp", "secret://scim-acme", "acme")));
        List<UserProfile> userStore = new ArrayList<>();
        List<ScimGroup> groupStore = new ArrayList<>();
        ScimService service = scimService(props, userStore, groupStore);
        service.authorize("Bearer token-acme");
        assertEquals("acme", service.tenant());
        assertEquals("acme-idp", service.provisioner());
        service.createUser(mapper.readTree("{\"userName\":\"acme-user\"}"));
        assertEquals("acme", userStore.get(0).getTenantId());
        service.authorize("Bearer token-default");
        assertEquals("default", service.tenant());
        assertEquals(0, service.listUsers(null, 1, 10).get("totalResults"),
                "default provisioner cannot see acme tenant users");
    }

    private HttpTransport.Response ok(String body) {
        return new HttpTransport.Response(200, body);
    }
}
