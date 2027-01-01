package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import com.example.spike.identity.application.IdentityProperties;
import com.example.spike.identity.application.IdentityService;
import com.example.spike.identity.directory.DirectoryCache;
import com.example.spike.identity.directory.DirectoryHttp;
import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.DirectorySyncService;
import com.example.spike.identity.directory.EntraGraphDirectoryProvider;
import com.example.spike.identity.directory.IdentityDirectoryProvider;
import com.example.spike.identity.directory.LdapDirectoryProvider;
import com.example.spike.identity.directory.LdapSearchClient;
import com.example.spike.identity.directory.LocalConfigDirectoryProvider;
import com.example.spike.identity.directory.Wso2ScimDirectoryProvider;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

/** Fake HTTP/LDAP seams: Entra Graph, WSO2 SCIM2 query, LDAP, sync, fallback, cache. */
class IdentityDirectoryTest {

    private DirectoryHttp http(HttpTransport transport) {
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString())).thenReturn("test-secret");
        return new DirectoryHttp(transport, new SecretResolverImpl(env),
                IdentityStubEgress.guard("login.microsoftonline.com",
                        "graph.microsoft.com", "wso2"));
    }

    private HttpTransport fakeTransport(Map<String, String> routes) {
        return (method, url, headers, body) -> {
            for (Map.Entry<String, String> route : routes.entrySet()) {
                if (url.contains(route.getKey())) {
                    return new HttpTransport.Response(200, route.getValue());
                }
            }
            return new HttpTransport.Response(404, "{}");
        };
    }

    @Test
    void entraPagingManagerGroupsAndDisabled() {
        DirectoryProperties props = new DirectoryProperties();
        props.setType(DirectoryProperties.TYPE_ENTRA);
        props.getEntra().setTenantId("tenant-guid");
        props.getEntra().setClientId("client");
        props.getEntra().setClientSecretRef("secret://entra");
        props.getEntra().setUserFilter("accountEnabled eq true");
        HttpTransport transport = fakeTransport(Map.of(
                "login.microsoftonline.com", "{\"access_token\":\"tok\",\"expires_in\":3600}",
                "/users?$select", "{\"value\":[{\"id\":\"u1\",\"userPrincipalName\":\"an@corp\",\"displayName\":\"An\",\"mail\":\"an@corp\",\"department\":\"IT\",\"jobTitle\":\"Dev\",\"accountEnabled\":true}],\"@odata.nextLink\":\"https://graph.microsoft.com/v1.0/users?page=2\"}",
                "users?page=2", "{\"value\":[{\"id\":\"u2\",\"userPrincipalName\":\"boss@corp\",\"displayName\":\"Boss\",\"accountEnabled\":false}]}",
                "/users/u1/manager", "{\"id\":\"u2\"}",
                "/users/u2/manager", "{}",
                "/groups?$select", "{\"value\":[{\"id\":\"g1\",\"displayName\":\"approvers\"}]}",
                "/groups/g1/transitiveMembers", "{\"value\":[{\"id\":\"u1\",\"userPrincipalName\":\"an@corp\"}]}"));
        // manager 404 path returns {} above; u2 manager text null is fine
        EntraGraphDirectoryProvider provider = new EntraGraphDirectoryProvider(props, http(transport));
        List<DirectoryUser> users = provider.listUsers("default");
        assertEquals(2, users.size());
        assertEquals("an@corp", users.get(0).id());
        assertEquals("u1", users.get(0).externalId());
        assertEquals("IT", users.get(0).department());
        assertEquals("Dev", users.get(0).jobTitle());
        assertEquals("u2", users.get(0).managerExternalId());
        assertEquals(List.of("approvers"), users.get(0).groups());
        assertFalse(users.get(1).active());
        List<DirectoryGroup> groups = provider.listGroups("default");
        assertEquals(List.of("an@corp"), groups.get(0).memberIds());
    }

    @Test
    void wso2ScimPagingAndMapping() {
        DirectoryProperties props = new DirectoryProperties();
        props.getWso2().setBaseUrl("https://wso2:9443/t/carbon.super/scim2");
        props.getWso2().setBearerTokenRef("secret://wso2");
        props.getWso2().setPageSize(1);
        HttpTransport transport = (method, url, headers, body) -> {
            assertTrue(headers.get("Authorization").startsWith("Bearer "));
            if (url.contains("/Users") && url.contains("startIndex=1")) {
                return new HttpTransport.Response(200, "{\"totalResults\":2,\"Resources\":[{"
                        + "\"id\":\"w1\",\"userName\":\"lan\",\"displayName\":\"Lan\",\"active\":true,"
                        + "\"emails\":[{\"value\":\"lan@corp\",\"primary\":true}],\"title\":\"QA\","
                        + "\"urn:ietf:params:scim:schemas:extension:enterprise:2.0:User\":"
                        + "{\"department\":\"Ops\",\"manager\":{\"value\":\"boss\"}},"
                        + "\"groups\":[{\"display\":\"approvers\"}]}]}");
            }
            if (url.contains("/Users")) {
                return new HttpTransport.Response(200,
                        "{\"totalResults\":2,\"Resources\":[{\"id\":\"w2\",\"userName\":\"boss\",\"active\":false}]}");
            }
            return new HttpTransport.Response(200, "{\"totalResults\":1,\"Resources\":[{"
                    + "\"id\":\"g1\",\"displayName\":\"approvers\","
                    + "\"members\":[{\"value\":\"w1\",\"display\":\"lan\"}]}]}");
        };
        Wso2ScimDirectoryProvider provider = new Wso2ScimDirectoryProvider(props, http(transport));
        List<DirectoryUser> users = provider.listUsers("default");
        assertEquals(2, users.size());
        assertEquals("Ops", users.get(0).department());
        assertEquals("boss", users.get(0).managerExternalId());
        assertEquals(List.of("approvers"), users.get(0).groups());
        assertFalse(users.get(1).active());
        assertEquals(List.of("lan"), provider.listGroups("default").get(0).memberIds());
    }

    @Test
    void ldapNestedGroupsManagerAndDisabled() {
        DirectoryProperties props = new DirectoryProperties();
        props.getLdap().setUserBaseDn("ou=people,dc=corp");
        props.getLdap().setGroupBaseDn("ou=groups,dc=corp");
        LdapSearchClient fake = (baseDn, filter, attrs) -> {
            if (baseDn.contains("people")) {
                return List.of(
                        new LdapSearchClient.LdapEntry("uid=an,ou=people,dc=corp", Map.of(
                                "sAMAccountName", List.of("an"), "displayName", List.of("An"),
                                "mail", List.of("an@corp"), "department", List.of("IT"),
                                "title", List.of("Dev"),
                                "manager", List.of("uid=boss,ou=people,dc=corp"),
                                "userAccountControl", List.of("512"))),
                        new LdapSearchClient.LdapEntry("uid=boss,ou=people,dc=corp", Map.of(
                                "sAMAccountName", List.of("boss"),
                                "userAccountControl", List.of("514"))));
            }
            return List.of(
                    new LdapSearchClient.LdapEntry("cn=approvers,ou=groups,dc=corp", Map.of(
                            "cn", List.of("approvers"),
                            "member", List.of("cn=it-team,ou=groups,dc=corp"))),
                    new LdapSearchClient.LdapEntry("cn=it-team,ou=groups,dc=corp", Map.of(
                            "cn", List.of("it-team"),
                            "member", List.of("uid=an,ou=people,dc=corp",
                                    "cn=approvers,ou=groups,dc=corp"))));
        };
        LdapDirectoryProvider provider = new LdapDirectoryProvider(props, fake);
        List<DirectoryUser> users = provider.listUsers("default");
        assertEquals("uid=boss,ou=people,dc=corp", users.get(0).managerExternalId());
        assertTrue(users.get(0).groups().containsAll(List.of("approvers", "it-team")));
        assertFalse(users.get(1).active());
        DirectoryGroup approvers = provider.listGroups("default").stream()
                .filter(g -> g.id().equals("approvers")).findFirst().orElseThrow();
        assertEquals(List.of("an"), approvers.memberIds());
    }

    @Test
    void syncUpsertsResolvesManagerAndTombstones() {
        List<UserProfile> store = new ArrayList<>();
        UserProfile stale = profile("default", "gone", "ext-gone", "microsoft-graph", true);
        store.add(stale);
        UserProfileRepository repo = inMemoryProfiles(store);
        DirectoryProperties props = new DirectoryProperties();
        DirectorySyncService sync = new DirectorySyncService(props, List.of(),
                new com.example.spike.org.application.OrgProfileSyncAdapter(repo, mock(com.example.spike.org.infrastructure.persistence.OrgUnitRepository.class), mock(com.example.spike.org.infrastructure.persistence.DelegateRuleRepository.class), mock(com.example.spike.org.infrastructure.persistence.UserPositionRepository.class)),
                new DirectoryCache(props));
        var result = sync.syncUsers("microsoft-graph", "default", List.of(
                new DirectoryUser("an@corp", "u1", "An", "an@corp", "IT", "Dev", true, "u2",
                        List.of(), "default"),
                new DirectoryUser("boss@corp", "u2", "Boss", null, null, null, true, null,
                        List.of(), "default")));
        assertEquals(2, result.upserted());
        assertEquals(1, result.tombstoned());
        UserProfile an = store.stream().filter(p -> p.getUserId().equals("an@corp")).findFirst().orElseThrow();
        assertEquals("boss@corp", an.getManagerUserId());
        assertEquals("u1", an.getExternalId());
        assertEquals("IT", an.getDepartment());
        assertTrue(an.getLastSyncAt() != null);
        assertFalse(stale.isActive());
    }

    @Test
    void identityServiceFallsBackToLocalOnProviderFailure() {
        DirectoryProperties props = new DirectoryProperties();
        props.setType(DirectoryProperties.TYPE_ENTRA);
        IdentityDirectoryProvider broken = new IdentityDirectoryProvider() {
            public String source() { return DirectoryProperties.TYPE_ENTRA; }
            public List<DirectoryUser> listUsers(String t) { throw new RuntimeException("graph down"); }
            public List<DirectoryGroup> listGroups(String t) { throw new RuntimeException("graph down"); }
        };
        LocalConfigDirectoryProvider local = new LocalConfigDirectoryProvider(new IdentityProperties());
        IdentityService service = new IdentityService(props, List.of(broken, local), local,
                new DirectoryCache(props),
                mock(com.example.spike.identity.sync.CanonicalGroupRepository.class),
                mock(com.example.spike.identity.sync.CanonicalMembershipService.class));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) service.users("default").get("items");
        assertFalse(items.isEmpty());
        assertEquals("local", items.get(0).get("source"));
    }

    @Test
    void localDirectoryGroupsAreEnsuredIntoCanonicalPerTenant() {
        // Seeded regression (BASE 2027-01-01): groups() reads the
        // canonical store only, but the local/config directory has
        // no IdP sync, so seed groups (approvers/managers) never
        // reached the picker and groupOfPeople submit failed 422
        // pickerValueNotFound. Local groups must be ensured into
        // canonical, scoped to their own tenant only.
        DirectoryProperties props = new DirectoryProperties();
        LocalConfigDirectoryProvider local =
                new LocalConfigDirectoryProvider(new IdentityProperties());
        var membership = mock(
                com.example.spike.identity.sync.CanonicalMembershipService.class);
        IdentityService service = new IdentityService(props, List.of(local),
                local, new DirectoryCache(props),
                mock(com.example.spike.identity.sync.CanonicalGroupRepository.class),
                membership);
        service.groups("default");
        org.mockito.Mockito.verify(membership).ensureGroup(
                "default", "approvers", "Approvers");
        org.mockito.Mockito.verify(membership).ensureGroup(
                "default", "managers", "Managers");
        org.mockito.Mockito.verify(membership,
                org.mockito.Mockito.never()).ensureGroup(
                org.mockito.ArgumentMatchers.eq("default"),
                org.mockito.ArgumentMatchers.eq("other-tenant-group"),
                org.mockito.ArgumentMatchers.anyString());
        service.groups("other");
        org.mockito.Mockito.verify(membership).ensureGroup(
                "other", "other-tenant-group", "Other Tenant Group");
        org.mockito.Mockito.verify(membership,
                org.mockito.Mockito.never()).ensureGroup(
                org.mockito.ArgumentMatchers.eq("other"),
                org.mockito.ArgumentMatchers.eq("approvers"),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void cacheHonoursTtl() {
        DirectoryProperties props = new DirectoryProperties();
        props.setCacheTtlSeconds(60);
        DirectoryCache cache = new DirectoryCache(props);
        AtomicLong calls = new AtomicLong();
        assertEquals("v1", cache.get("k", () -> "v" + calls.incrementAndGet()));
        assertEquals("v1", cache.get("k", () -> "v" + calls.incrementAndGet()));
        cache.invalidateAll();
        assertEquals("v2", cache.get("k", () -> "v" + calls.incrementAndGet()));
    }

    static UserProfile profile(String tenant, String userId, String externalId, String source, boolean active) {
        UserProfile profile = new UserProfile();
        profile.setTenantId(tenant);
        profile.setUserId(userId);
        profile.setDisplayName(userId);
        profile.setExternalId(externalId);
        profile.setSource(source);
        profile.setActive(active);
        return profile;
    }

    public static UserProfileRepository inMemoryProfiles(List<UserProfile> store) {
        UserProfileRepository repo = mock(UserProfileRepository.class);
        AtomicLong ids = new AtomicLong(100);
        when(repo.save(any(UserProfile.class))).thenAnswer(inv -> {
            UserProfile profile = inv.getArgument(0);
            if (profile.getId() == null) {
                setId(profile, ids.incrementAndGet());
            }
            if (!store.contains(profile)) {
                store.add(profile);
            }
            return profile;
        });
        when(repo.findByTenantIdAndUserId(anyString(), anyString())).thenAnswer(inv ->
                store.stream().filter(p -> p.getTenantId().equals(inv.getArgument(0))
                        && p.getUserId().equals(inv.getArgument(1))).findFirst());
        when(repo.findByTenantIdAndExternalId(anyString(), anyString())).thenAnswer(inv ->
                store.stream().filter(p -> p.getTenantId().equals(inv.getArgument(0))
                        && java.util.Objects.equals(p.getExternalId(), inv.getArgument(1))).findFirst());
        when(repo.findByTenantIdAndId(anyString(), any())).thenAnswer(inv ->
                store.stream().filter(p -> p.getTenantId().equals(inv.getArgument(0))
                        && java.util.Objects.equals(p.getId(), inv.getArgument(1))).findFirst());
        when(repo.findByTenantIdAndSource(anyString(), anyString())).thenAnswer(inv ->
                store.stream().filter(p -> p.getTenantId().equals(inv.getArgument(0))
                        && java.util.Objects.equals(p.getSource(), inv.getArgument(1))).toList());
        when(repo.findByTenantIdOrderByUserIdAsc(anyString())).thenAnswer(inv ->
                store.stream().filter(p -> p.getTenantId().equals(inv.getArgument(0))).toList());
        return repo;
    }

    static void setId(Object entity, long id) {
        try {
            var field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static Optional<UserProfile> unused() { return Optional.empty(); }
}
