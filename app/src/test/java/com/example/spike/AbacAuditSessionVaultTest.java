package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.identity.application.BffSessionService;
import com.example.spike.identity.saml.SamlReplayCache;
import com.example.spike.identity.session.ClusterSessionStore;
import com.example.spike.identity.session.SessionCrypto;
import com.example.spike.identity.session.BffSessionRepository;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.application.UnifiedAuditService;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.application.PlatformSecretResolver;
import com.example.spike.secrets.infrastructure.SecretHttpTransport;
import com.example.spike.secrets.infrastructure.SecretVaultProperties;
import com.example.spike.security.api.AbacModels.ResourceContext;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * Batch2: ABAC policy (subject/relation/org/authority/SoD + legacy
 * groups), Work view/claim/comment/document enforcement, unified
 * audit query/export/tenant isolation, JDBC cluster session/pending/
 * SAML replay, and Vault/AWS/Azure secret resolution with cache TTL.
 * Seeded org: officer1 -> manager1 -> director1 (branch > credit).
 */
@SpringBootTest
class AbacAuditSessionVaultTest {
    private static final SecretContext OPERATOR =
            SecretContext.operator(SecretContext.Purpose.OPERATOR);

    @Autowired private WebApplicationContext context;
    @Autowired private SecurityPolicyService policies;
    @Autowired private UnifiedAuditService audit;
    @Autowired private BffSessionService sessions;
    @Autowired private ClusterSessionStore clusterStore;
    @Autowired private SamlReplayCache replayCache;
    @Autowired private BffSessionRepository sessionRows;
    @Autowired private TaskService taskService;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String savePolicy(String key, String body) throws Exception {
        mockMvc.perform(post("/api/design/security-policies")
                        .header("X-User", "admin1").header("X-Tenant", "default")
                        .header("X-Groups", "access-modeling-write,admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(key));
        return key;
    }

    private ResourceContext resource() {
        return new ResourceContext("task", "t1", "loan", "owner1",
                "manager1", List.of("officer1"), List.of("approvers"),
                List.of("watcherP"), List.of("watcher1"), "officer1",
                Map.of("loanAmount", 300_000_000,
                        "securityPolicyKey", "x"),
                Set.of());
    }

    @Test
    void abacRelationsAuthoritySodDenyAndLegacy() throws Exception {
        String key = "abac-" + System.nanoTime();
        savePolicy(key, "{\"key\":\"" + key + "\",\"rules\":["
                + "{\"effect\":\"allow\",\"actions\":[\"view\"],"
                + "\"relation\":\"candidate\"},"
                + "{\"effect\":\"allow\",\"actions\":[\"comment\"],"
                + "\"relation\":\"watcher\"},"
                + "{\"effect\":\"allow\",\"actions\":[\"complete\"],"
                + "\"relation\":\"managerChain\",\"authority\":true,"
                + "\"amountVariable\":\"loanAmount\",\"sod\":true},"
                + "{\"effect\":\"allow\",\"actions\":[\"document\"],"
                + "\"orgUnit\":\"branch\"},"
                + "{\"effect\":\"allow\",\"actions\":[\"edit\"],"
                + "\"position\":\"manager\"},"
                + "{\"effect\":\"deny\",\"actions\":[\"view\"],"
                + "\"subject\":{\"type\":\"user\",\"key\":\"officer1\"}}"
                + "]}");
        var resource = resource();
        // Deny wins over candidate allow for officer1 view.
        assertThat(policies.evaluate("default", "officer1",
                Set.of("access-forms"), key, "view", resource, true)
                .allowed()).isFalse();
        // Candidate group member views.
        assertThat(policies.evaluate("default", "someone",
                Set.of("approvers"), key, "view", resource, false)
                .allowed()).isTrue();
        // Watcher comments, non-watcher does not.
        assertThat(policies.evaluate("default", "watcher1", Set.of(), key,
                "comment", resource, false).allowed()).isTrue();
        assertThat(policies.evaluate("default", "someone", Set.of(), key,
                "comment", resource, false).allowed()).isFalse();
        // Manager chain + authority (director limit covers 300M) + SoD.
        assertThat(policies.evaluate("default", "director1", Set.of(), key,
                "complete", resource, true).allowed()).isTrue();
        // Initiator cannot complete own (SoD + not manager chain).
        assertThat(policies.evaluate("default", "officer1", Set.of(), key,
                "complete", resource, false).allowed()).isFalse();
        // Org subtree: officer1 is in credit under branch.
        assertThat(policies.evaluate("default", "officer1", Set.of(), key,
                "document", resource, false).allowed()).isTrue();
        // Position holder edits.
        assertThat(policies.evaluate("default", "manager1", Set.of(), key,
                "edit", resource, false).allowed()).isTrue();
        // No allow rule for assign -> deny.
        assertThat(policies.evaluate("default", "director1", Set.of(), key,
                "assign", resource, false).allowed()).isFalse();

        // Legacy allowedGroups still applies to every action.
        String legacy = "legacy-" + System.nanoTime();
        savePolicy(legacy, "{\"key\":\"" + legacy
                + "\",\"allowedGroups\":[\"approvers\"]}");
        assertThat(policies.evaluate("default", "someone",
                Set.of("approvers"), legacy, "complete", resource, false)
                .allowed()).isTrue();
        assertThat(policies.evaluate("default", "someone",
                Set.of("users"), legacy, "view", resource, false)
                .allowed()).isFalse();
    }

    @Test
    void workViewClaimCommentDocumentEnforced() throws Exception {
        String key = "work-abac-" + System.nanoTime();
        savePolicy(key, "{\"key\":\"" + key + "\",\"rules\":["
                + "{\"effect\":\"allow\",\"actions\":[\"view\",\"assign\","
                + "\"comment\",\"document\"],\"relation\":\"candidate\"}]}");
        Task task = taskService.newTask();
        task.setName("abac-task-" + System.nanoTime());
        taskService.saveTask(task);
        taskService.addCandidateUser(task.getId(), "officer1");
        taskService.setVariable(task.getId(), "securityPolicyKey", key);
        taskService.setVariable(task.getId(), "initiator", "requester");
        try {
            // Unknown caller id: not in the tenant directory, so the
            // Work gate refuses every verb (403) before ABAC runs.
            mockMvc.perform(get("/api/work/tasks")
                            .header("X-User", "outsider")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms"))
                    .andExpect(status().isForbidden());
            // Denied user (directory member, not a candidate): task
            // hidden from inbox, claim/comment 403 by the ABAC rule.
            String deniedList = mockMvc.perform(get("/api/work/tasks")
                            .header("X-User", "manager1")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms"))
                    .andExpect(status().isOk()).andReturn().getResponse()
                    .getContentAsString();
            assertThat(deniedList).doesNotContain(task.getId());
            mockMvc.perform(post("/api/work/tasks/" + task.getId() + "/claim")
                            .header("X-User", "manager1")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/work/tasks/" + task.getId()
                                    + "/comments")
                            .header("X-User", "manager1")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"message\":\"hi\"}"))
                    .andExpect(status().isForbidden());
            // Candidate: visible, comment + document + claim succeed.
            String allowedList = mockMvc.perform(get("/api/work/tasks")
                            .header("X-User", "officer1")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms"))
                    .andExpect(status().isOk()).andReturn().getResponse()
                    .getContentAsString();
            assertThat(allowedList).contains(task.getId());
            mockMvc.perform(post("/api/work/tasks/" + task.getId()
                                    + "/comments")
                            .header("X-User", "officer1")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"message\":\"ok\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message").value("ok"));
            mockMvc.perform(post("/api/work/tasks/" + task.getId()
                                    + "/documents")
                            .header("X-User", "officer1")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"note.txt\","
                                    + "\"contentBase64\":\"aGk=\","
                                    + "\"contentType\":\"text/plain\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value("note.txt"));
            mockMvc.perform(get("/api/work/tasks/" + task.getId()
                                    + "/documents")
                            .header("X-User", "officer1")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].name")
                            .value("note.txt"));
            mockMvc.perform(post("/api/work/tasks/" + task.getId() + "/claim")
                            .header("X-User", "officer1")
                            .header("X-Tenant", "default")
                            .header("X-Groups", "access-forms"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assignee").value("officer1"));
        } finally {
            taskService.deleteTask(task.getId(), true);
        }
    }

    @Test
    void unifiedAuditQueryExportTenantIsolation() throws Exception {
        String marker = "marker-" + System.nanoTime();
        audit.record("default", AuditDefaults.LOGIN, "test.login", "alice",
                "session", marker, AuditDefaults.SUCCESS, "password=hunter2");
        audit.record("other", AuditDefaults.LOGIN, "test.login", "alice",
                "session", marker, AuditDefaults.SUCCESS, null);
        String body = mockMvc.perform(get("/api/audit")
                        .param("category", "LOGIN").param("actor", "alice")
                        .param("resourceId", marker)
                        .header("X-User", "admin1")
                        .header("X-Tenant", "default")
                        .header("X-Groups", "admin"))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        var items = objectMapper.readTree(body).path("items");
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).path("detail").asText())
                .doesNotContain("hunter2");
        String csv = mockMvc.perform(get("/api/audit/export")
                        .param("format", "csv").param("resourceId", marker)
                        .header("X-User", "admin1")
                        .header("X-Tenant", "default")
                        .header("X-Groups", "access-hub"))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(csv).contains("test.login").doesNotContain("hunter2");
        mockMvc.perform(get("/api/audit")
                        .header("X-User", "bob").header("X-Tenant", "default")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isForbidden());
    }

    @Test
    void clusterSessionPendingAndReplayInDb() {
        assertThat(clusterStore.isJdbc()).isTrue();
        var created = sessions.create("cluster-user", "default",
                List.of("access-forms"), "Cluster", null, "sid-1", "oidc");
        sessions.attachTokens(created.sessionId(), "access-x", "refresh-x",
                "id-x", Instant.now().plusSeconds(3600), "sub-1");
        var found = sessions.find(created.sessionId());
        assertThat(found).isPresent();
        assertThat(found.get().getAccessToken()).isEqualTo("access-x");
        assertThat(found.get().getSubject()).isEqualTo("sub-1");
        // Row keyed by hash, raw cookie value is not the PK.
        assertThat(sessionRows.findById(created.sessionId())).isEmpty();
        assertThat(sessionRows.findById(
                SessionCrypto.hash(created.sessionId()))).isPresent();
        // Revoke by subject (other node would see the same DB delete).
        assertThat(sessions.destroyBySidOrSubject(null, "sub-1"))
                .isEqualTo(1);
        assertThat(sessions.find(created.sessionId())).isEmpty();

        // Pending login: one-time consume.
        String state = "state-" + System.nanoTime();
        clusterStore.putPending(state, new ClusterSessionStore.PendingRow(
                "nonce", "verifier", "/", Instant.now().plusSeconds(600)));
        assertThat(clusterStore.consumePending(state, Instant.now()))
                .isPresent();
        assertThat(clusterStore.consumePending(state, Instant.now()))
                .isEmpty();

        // SAML replay: assertion consumed once cluster-wide.
        String assertion = "assertion-" + System.nanoTime();
        Instant now = Instant.now();
        assertThat(replayCache.consumeAssertion(assertion,
                now.plusSeconds(300), now)).isTrue();
        assertThat(replayCache.consumeAssertion(assertion,
                now.plusSeconds(300), now)).isFalse();
        replayCache.rememberIssuedRequest("req-" + assertion, now);
        assertThat(replayCache.consumeIssuedRequest("req-" + assertion, now))
                .isTrue();
        assertThat(replayCache.consumeIssuedRequest("req-" + assertion, now))
                .isFalse();
    }

    @Test
    void secretVaultAwsAzureEnvAndCacheRotation() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("VAULT_TOKEN", "vault-token")
                .withProperty("AWS_ACCESS_KEY_ID", "AKIDEXAMPLE")
                .withProperty("AWS_SECRET_ACCESS_KEY", "aws-secret")
                .withProperty("MY_ENV_SECRET", "env-value")
                .withProperty("sr.secrets.legacy", "legacy-value");
        SecretVaultProperties props = new SecretVaultProperties();
        props.setCacheTtlSeconds(300);
        props.getVault().setEnabled(true);
        props.getVault().setAddress("https://vault.example:8200");
        props.getAws().setEnabled(true);
        props.getAws().setRegion("ap-southeast-1");
        props.getAzure().setEnabled(true);
        props.getAzure().setVaultUrl("https://kv.example");
        props.getAzure().setAccessTokenRef("secret://env/AZURE_TOKEN");
        env.withProperty("AZURE_TOKEN", "azure-token");
        AtomicInteger vaultCalls = new AtomicInteger();
        SecretHttpTransport fake = (method, uri, headers, body) -> {
            if (uri.contains("vault.example")) {
                assertThat(headers).containsEntry("X-Vault-Token",
                        "vault-token");
                int call = vaultCalls.incrementAndGet();
                return new SecretHttpTransport.Response(200,
                        "{\"data\":{\"data\":{\"password\":\"vault-v"
                                + call + "\"},\"metadata\":{\"version\":"
                                + call + "}}}");
            }
            if (uri.contains("secretsmanager")) {
                assertThat(headers.get("Authorization"))
                        .startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/");
                assertThat(body).contains("db-creds");
                return new SecretHttpTransport.Response(200,
                        "{\"SecretString\":\"{\\\"password\\\":\\\"aws-pw\\\"}\","
                                + "\"VersionId\":\"v1\"}");
            }
            if (uri.contains("kv.example")) {
                assertThat(headers).containsEntry("Authorization",
                        "Bearer azure-token");
                return new SecretHttpTransport.Response(200,
                        "{\"value\":\"azure-value\","
                                + "\"id\":\"https://kv.example/secrets/x/v9\"}");
            }
            return new SecretHttpTransport.Response(404, "{}");
        };
        PlatformSecretResolver resolver =
                new PlatformSecretResolver(env, props, fake);
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://env/MY_ENV_SECRET"))
                .isEqualTo("env-value");
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://legacy"))
                .isEqualTo("legacy-value");
        assertThat(resolver.resolve(OPERATOR, "secret://vault/app/db#password")
                .value()).isEqualTo("vault-v1");
        // Cached within TTL; invalidate = rotation re-read.
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://vault/app/db#password"))
                .isEqualTo("vault-v1");
        resolver.invalidate(OPERATOR, "secret://vault/app/db#password");
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://vault/app/db#password"))
                .isEqualTo("vault-v2");
        assertThat(resolver.resolveOrNull(OPERATOR, "secret://aws/db-creds#password"))
                .isEqualTo("aws-pw");
        assertThat(resolver.resolve(OPERATOR, "secret://azure/x").version())
                .isEqualTo("v9");
        assertThatThrownBy(() -> resolver.resolve(OPERATOR, "plain-secret"))
                .isInstanceOf(
                        PlatformSecretResolver.SecretResolutionException.class);
    }
}
