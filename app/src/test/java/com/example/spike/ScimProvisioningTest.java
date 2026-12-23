package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.directory.DirectoryCache;
import com.example.spike.identity.directory.DirectoryHttp;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.scim.ScimController;
import com.example.spike.identity.directory.scim.ScimGroup;
import com.example.spike.identity.directory.scim.ScimGroupRepository;
import com.example.spike.identity.directory.scim.ScimService;
import com.example.spike.identity.sync.CanonicalGroupRepository;
import com.example.spike.identity.sync.GroupMemberRepository;
import com.example.spike.identity.sync.IdentitySyncEngine;
import com.example.spike.identity.sync.IdentitySyncRun;
import com.example.spike.identity.sync.IdentitySyncRunRepository;
import com.example.spike.identity.sync.IdentitySyncStateRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

/** SCIM 2.0 server: auth, Users/Groups CRUD+PATCH, filter/paging, discovery, tombstone. */
class ScimProvisioningTest {
    private static final String TOKEN = "provisioner-token";
    private final ObjectMapper mapper = new ObjectMapper();
    private List<UserProfile> userStore;
    private List<ScimGroup> groupStore;
    private ScimService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        userStore = new ArrayList<>();
        groupStore = new ArrayList<>();
        DirectoryProperties props = new DirectoryProperties();
        props.getScim().setEnabled(true);
        props.getScim().setProvisionerTokenRef("secret://scim-token");
        props.getScim().setTenantId("default");
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString())).thenReturn(TOKEN);
        DirectoryHttp http = new DirectoryHttp(
                (m, u, h, b) -> { throw new UnsupportedOperationException(); },
                new SecretResolverImpl(env));
        var profileRepo = IdentityDirectoryTest.inMemoryProfiles(userStore);
        var groupRepo = inMemoryGroups(groupStore);
        var profileSync = new com.example.spike.org.application.OrgProfileSyncAdapter(profileRepo, mock(com.example.spike.org.infrastructure.persistence.OrgUnitRepository.class), mock(com.example.spike.org.infrastructure.persistence.DelegateRuleRepository.class), mock(com.example.spike.org.infrastructure.persistence.UserPositionRepository.class));
        service = new ScimService(props, http, profileSync, groupRepo,
                new DirectoryCache(props),
                new com.example.spike.identity.directory.ScimManagedDirectoryProvider(
                        profileSync, groupRepo),
                new org.springframework.beans.factory.ObjectProvider<>() {
                    public com.example.spike.identity.sync.IdentitySyncEngine getObject()
                            throws org.springframework.beans.BeansException { return null; }
                    public com.example.spike.identity.sync.IdentitySyncEngine getObject(Object... args)
                            throws org.springframework.beans.BeansException { return null; }
                    public com.example.spike.identity.sync.IdentitySyncEngine getIfAvailable()
                            throws org.springframework.beans.BeansException { return null; }
                    public com.example.spike.identity.sync.IdentitySyncEngine getIfUnique()
                            throws org.springframework.beans.BeansException { return null; }
                });
        mockMvc = MockMvcBuilders.standaloneSetup(new ScimController(service)).build();
    }

    @Test
    void authRequiredAndDiscovery() throws Exception {
        mockMvc.perform(get("/scim/v2/Users")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/scim/v2/Users").header("Authorization", "Bearer wrong"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/scim/v2/ServiceProviderConfig")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.patch.supported").value(true));
        mockMvc.perform(get("/scim/v2/ResourceTypes").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalResults").value(2));
        mockMvc.perform(get("/scim/v2/Schemas").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.Resources[0].name").value("User"));
    }

    @Test
    void userCrudPatchFilterPagingAndTombstone() throws Exception {
        String created = mockMvc.perform(post("/scim/v2/Users")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType("application/scim+json")
                        .content("{\"schemas\":[\"urn:ietf:params:scim:schemas:core:2.0:User\"],"
                                + "\"userName\":\"an\",\"externalId\":\"ext-1\",\"displayName\":\"An\","
                                + "\"active\":true,\"title\":\"Dev\","
                                + "\"emails\":[{\"value\":\"an@corp\",\"primary\":true}],"
                                + "\"urn:ietf:params:scim:schemas:extension:enterprise:2.0:User\":"
                                + "{\"department\":\"IT\",\"manager\":{\"displayName\":\"boss\"}}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userName").value("an"))
                .andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(created).path("id").asText();
        UserProfile stored = userStore.get(0);
        assertEquals("scim", stored.getSource());
        assertEquals("IT", stored.getDepartment());
        assertEquals("boss", stored.getManagerUserId());
        assertTrue(stored.getLastSyncAt() != null);

        service.createUser(mapper.readTree("{\"userName\":\"boss\",\"active\":true}"));
        var filtered = service.listUsers("userName eq \"an\"", 1, 10);
        assertEquals(1, filtered.get("totalResults"));
        var page = service.listUsers(null, 2, 1);
        assertEquals(2, page.get("totalResults"));
        assertEquals(1, ((List<?>) page.get("Resources")).size());
        assertEquals(0, service.listUsers("active eq false", 1, 10).get("totalResults"));

        // Entra-style deprovision PATCH
        mockMvc.perform(patch("/scim/v2/Users/" + id)
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"schemas\":[\"urn:ietf:params:scim:api:messages:2.0:PatchOp\"],"
                                + "\"Operations\":[{\"op\":\"replace\",\"path\":\"active\",\"value\":false}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
        assertFalse(stored.isActive());

        service.deleteUser(id);
        assertEquals(2, userStore.size()); // tombstone, not hard delete
        assertThrows(ScimService.ScimException.class, () -> service.getUser("missing"));
    }

    @Test
    void groupCrudAndPatchMembers() throws Exception {
        service.createUser(mapper.readTree("{\"userName\":\"an\"}"));
        String created = mockMvc.perform(post("/scim/v2/Groups")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType("application/scim+json")
                        .content("{\"displayName\":\"approvers\",\"externalId\":\"g-ext\","
                                + "\"members\":[{\"value\":\"an\",\"display\":\"an\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.members[0].display").value("an"))
                .andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(created).path("id").asText();

        service.patchGroup(id, mapper.readTree(
                "{\"Operations\":[{\"op\":\"add\",\"path\":\"members\","
                        + "\"value\":[{\"value\":\"boss\",\"display\":\"boss\"}]}]}"));
        assertTrue(groupStore.get(0).getMemberUserIds().containsAll(List.of("an", "boss")));

        service.patchGroup(id, mapper.readTree(
                "{\"Operations\":[{\"op\":\"remove\","
                        + "\"path\":\"members[value eq \\\"an\\\"]\"}]}"));
        assertFalse(groupStore.get(0).getMemberUserIds().contains("an"));

        assertEquals(1, service.listGroups("displayName co \"approv\"", 1, 10).get("totalResults"));
        var user = service.getUser("an");
        assertEquals(0, ((List<?>) user.get("groups")).size());
        service.deleteGroup(id);
        assertTrue(groupStore.isEmpty());
    }

    /**
     * Freeze pin (step 6a Senior QA major): canonical sync drops a
     * manager that does not exist yet, so the create/replace/patch
     * response must be the post-sync view — no manager in the
     * enterprise extension, and the create etag must be usable as
     * If-Match on the following PUT (not 412). Uses the real
     * IdentitySyncEngine over in-memory stores; the other tests in
     * this class run with no sync engine and cannot see the defect.
     */
    @Test
    void unknownManagerResponseIsPostSyncViewWithUsableEtag() throws Exception {
        List<UserProfile> users = new ArrayList<>();
        List<ScimGroup> groups = new ArrayList<>();
        DirectoryProperties props = new DirectoryProperties();
        props.getScim().setEnabled(true);
        props.getScim().setProvisionerTokenRef("secret://scim-token");
        props.getScim().setTenantId("default");
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString())).thenReturn(TOKEN);
        DirectoryHttp http = new DirectoryHttp(
                (m, u, h, b) -> { throw new UnsupportedOperationException(); },
                new SecretResolverImpl(env));
        var profileSync = new com.example.spike.org.application.OrgProfileSyncAdapter(
                IdentityDirectoryTest.inMemoryProfiles(users),
                mock(com.example.spike.org.infrastructure.persistence.OrgUnitRepository.class),
                mock(com.example.spike.org.infrastructure.persistence.DelegateRuleRepository.class),
                mock(com.example.spike.org.infrastructure.persistence.UserPositionRepository.class));
        var groupRepo = inMemoryGroups(groups);
        var cache = new DirectoryCache(props);
        var runs = mock(IdentitySyncRunRepository.class);
        when(runs.save(any(IdentitySyncRun.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        var txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(mock(TransactionStatus.class));
        IdentitySyncEngine engine = new IdentitySyncEngine(props, List.of(),
                profileSync, mock(CanonicalGroupRepository.class),
                mock(GroupMemberRepository.class), runs,
                mock(IdentitySyncStateRepository.class),
                mock(BffSessionService.class), mock(TaskService.class),
                mock(CmmnTaskService.class), cache, txManager,
                mock(AuditTrail.class), providerOf(null));
        ScimService scim = new ScimService(props, http, profileSync, groupRepo,
                cache,
                new com.example.spike.identity.directory.ScimManagedDirectoryProvider(
                        profileSync, groupRepo),
                providerOf(engine));

        String body = "{\"userName\":\"an\",\"displayName\":\"An\",\"active\":true,"
                + "\"urn:ietf:params:scim:schemas:extension:enterprise:2.0:User\":"
                + "{\"manager\":{\"displayName\":\"ghost-manager\"}}}";
        var created = scim.createUser(mapper.readTree(body));
        assertFalse(((Map<?, ?>) created.get(ScimService.ENTERPRISE_SCHEMA))
                        .containsKey("manager"),
                "post-sync create view must not carry the unknown manager");
        String id = String.valueOf(created.get("id"));
        String etag = String.valueOf(
                ((Map<?, ?>) created.get("meta")).get("version"));

        // If-Match PUT with the create etag: freeze 200, pre-fix 412.
        var replaced = scim.replaceUser(id, mapper.readTree(body), etag);
        assertFalse(((Map<?, ?>) replaced.get(ScimService.ENTERPRISE_SCHEMA))
                        .containsKey("manager"),
                "post-sync replace view must not carry the unknown manager");

        // Patch path: seed the ghost manager back into the stored row;
        // the patch response must again be the post-sync view.
        users.get(0).setManagerUserId("ghost-manager");
        var patched = scim.patchUser(id, mapper.readTree(
                "{\"Operations\":[{\"op\":\"replace\",\"path\":\"title\","
                        + "\"value\":\"Dev\"}]}"),
                scim.etag(scim.getUser(id)));
        assertEquals("Dev", patched.get("title"));
        assertFalse(((Map<?, ?>) patched.get(ScimService.ENTERPRISE_SCHEMA))
                        .containsKey("manager"),
                "post-sync patch view must not carry the unknown manager");
    }

    private static <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<>() {
            public T getObject() { return value; }
            public T getObject(Object... args) { return value; }
            public T getIfAvailable() { return value; }
            public T getIfUnique() { return value; }
        };
    }

    private ScimGroupRepository inMemoryGroups(List<ScimGroup> store) {
        ScimGroupRepository repo = mock(ScimGroupRepository.class);
        AtomicLong ids = new AtomicLong(200);
        when(repo.save(any(ScimGroup.class))).thenAnswer(inv -> {
            ScimGroup group = inv.getArgument(0);
            if (group.getId() == null) {
                IdentityDirectoryTest.setId(group, ids.incrementAndGet());
            }
            if (!store.contains(group)) {
                store.add(group);
            }
            return group;
        });
        when(repo.findByTenantIdOrderByDisplayNameAsc(anyString())).thenAnswer(inv ->
                store.stream().filter(g -> g.getTenantId().equals(inv.getArgument(0))).toList());
        when(repo.findByTenantIdAndId(anyString(), any())).thenAnswer(inv ->
                store.stream().filter(g -> g.getTenantId().equals(inv.getArgument(0))
                        && java.util.Objects.equals(g.getId(), inv.getArgument(1))).findFirst());
        when(repo.findByTenantIdAndDisplayName(anyString(), anyString())).thenAnswer(inv ->
                store.stream().filter(g -> g.getTenantId().equals(inv.getArgument(0))
                        && g.getDisplayName().equals(inv.getArgument(1))).findFirst());
        when(repo.findByTenantIdAndExternalId(anyString(), anyString())).thenAnswer(inv ->
                store.stream().filter(g -> g.getTenantId().equals(inv.getArgument(0))
                        && java.util.Objects.equals(g.getExternalId(), inv.getArgument(1))).findFirst());
        org.mockito.Mockito.doAnswer(inv -> {
            store.remove(inv.getArgument(0));
            return null;
        }).when(repo).delete(any(ScimGroup.class));
        return repo;
    }
}
