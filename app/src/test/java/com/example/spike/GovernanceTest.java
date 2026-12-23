package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.example.spike.governance.application.StructuralDiff;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Governance: unified revision diff, deployment approval with
 * self-approval blocked, app git (local bare), custom app roles,
 * tenant isolation and permission 403.
 *
 * <p>2026-12-23 fail-open closure: the fixture creator (alice) is
 * owner-admin by explicit bootstrap at app creation; every other
 * actor (bob approver, carol viewer/approver) is assigned
 * explicitly. No assertion may rely on "no assignment = all
 * permissions" any more.
 */
@SpringBootTest(properties = {
        "spike.governance.git-dir=/tmp/flowable-governance-test-git",
        "spike.governance.git-remote-allowed-dir="
                + "/tmp/flowable-governance-test-remotes"})
class GovernanceTest {

    private static final String WRITE = "access-modeling-write";
    private static final String READ = "access-design";

    @Autowired private WebApplicationContext context;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String user, String tenant, String groups) {
        return builder.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", groups);
    }

    private String fixture() throws Exception {
        String tenant = "gov-" + UUID.randomUUID().toString()
                .substring(0, 8);
        mockMvc.perform(as(post("/api/design/workspaces"), "alice",
                        tenant, WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"ws\",\"name\":\"WS\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post("/api/design/apps"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"appOne\",\"name\":\"App One\","
                                + "\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post("/api/design/sequences"), "alice",
                        tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"caseSeq\",\"name\":\"Case Seq\","
                                + "\"start\":1,\"increment\":1}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post("/api/design/models"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"caseSeq\",\"name\":\"Case Seq\","
                                + "\"type\":\"sequence\","
                                + "\"workspaceKey\":\"ws\","
                                + "\"appKey\":\"appOne\","
                                + "\"refKey\":\"caseSeq\"}"))
                .andExpect(status().isOk());
        return tenant;
    }

    /** Owner (alice) creates a role and assigns it. */
    private void grantRole(String tenant, String roleKey,
                           String permissionsJson,
                           String subjectType, String subjectKey)
            throws Exception {
        String gov = "/api/design/governance/apps/appOne";
        mockMvc.perform(as(post(gov + "/roles"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + roleKey
                                + "\",\"permissions\":"
                                + permissionsJson + "}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(gov + "/roles/assignments"),
                        "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleKey\":\"" + roleKey
                                + "\",\"subjectType\":\""
                                + subjectType
                                + "\",\"subjectKey\":\""
                                + subjectKey + "\"}"))
                .andExpect(status().isOk());
    }

    private long auditCount(String tenant, String action)
            throws Exception {
        String body = mockMvc.perform(as(get("/api/audit")
                        .param("category", "GOVERNANCE")
                        .param("action", action)
                        .param("limit", "500"),
                        "root", tenant, "admin"))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return json(body).path("items").size();
    }

    private JsonNode json(String content) throws Exception {
        return mapper.readTree(content);
    }

    @Test
    void structuralDiffCoversElementsAndXml() throws Exception {
        StructuralDiff differ = new StructuralDiff();
        var diff = differ.diff(
                json("{\"components\":[{\"id\":\"a\",\"label\":\"A\"},"
                        + "{\"id\":\"b\",\"label\":\"B\"}],"
                        + "\"xml\":\"<definitions><process id=\\\"p\\\">"
                        + "<userTask id=\\\"t1\\\" name=\\\"Old\\\"/>"
                        + "</process></definitions>\"}"),
                json("{\"components\":[{\"id\":\"a\",\"label\":\"A2\"},"
                        + "{\"id\":\"c\",\"label\":\"C\"}],"
                        + "\"xml\":\"<definitions><process id=\\\"p\\\">"
                        + "<userTask id=\\\"t1\\\" name=\\\"New\\\"/>"
                        + "<serviceTask id=\\\"t2\\\"/>"
                        + "</process></definitions>\"}"));
        assertThat((Integer) diff.get("total")).isGreaterThanOrEqualTo(5);
        String changes = String.valueOf(diff.get("changes"));
        assertThat(changes).contains("components[id=a].label")
                .contains("components[id=b].label")
                .contains("components[id=c].label")
                .contains("userTask[id=t1]@name");
    }

    @Test
    void revisionDiffApprovalGitAndRoles() throws Exception {
        String tenant = fixture();
        String gov = "/api/design/governance/apps/appOne";

        // Explicit bootstrap: creator alice is owner-admin, audited
        // exactly once even when the create is repeated (upsert).
        mockMvc.perform(as(get(gov + "/roles"), "alice", tenant,
                        READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.myPermissions.length()")
                        .value(5))
                .andExpect(jsonPath("$.assignments.length()")
                        .value(1))
                .andExpect(jsonPath("$.assignments[0].subjectKey")
                        .value("alice"))
                .andExpect(jsonPath("$.assignments[0].roleKey")
                        .value("appAdmin"));
        mockMvc.perform(as(post("/api/design/apps"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"appOne\","
                                + "\"name\":\"App One\","
                                + "\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isOk());
        assertThat(auditCount(tenant, "app.bootstrap.owner"))
                .isEqualTo(1);
        // Fail-closed from the start: unassigned write user dave
        // gets nothing (previously all permissions).
        mockMvc.perform(as(get(gov + "/policy"), "dave", tenant,
                        WRITE))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(put(gov + "/policy"), "dave", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvalRequired\":false}"))
                .andExpect(status().isForbidden());
        String daveApps = mockMvc.perform(as(get("/api/design/apps"),
                        "dave", tenant, WRITE))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(daveApps).doesNotContain("appOne");
        // Bob approves below: assign the approver role explicitly.
        grantRole(tenant, "approver", "[\"view\",\"approve\"]",
                "user", "bob");

        // Revision capture v1, change definition, capture v2, diff.
        mockMvc.perform(as(post(gov + "/models/sequence/caseSeq/revisions"),
                        "alice", tenant, WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seq").value(1));
        mockMvc.perform(as(put("/api/design/sequences/caseSeq"), "alice",
                        tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Case Sequence\","
                                + "\"start\":100,\"increment\":5}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(get(gov + "/models/sequence/caseSeq/revisions"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].seq").value(2))
                .andExpect(jsonPath("$[1].seq").value(1));
        mockMvc.perform(as(get(gov + "/models/sequence/caseSeq/diff"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from.seq").value(1))
                .andExpect(jsonPath("$.to.seq").value(2))
                .andExpect(jsonPath("$.total").value(
                        org.hamcrest.Matchers.greaterThan(0)));

        // Approval policy on: direct deploy blocked 409.
        mockMvc.perform(as(put(gov + "/policy"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvalRequired\":true,"
                                + "\"gitSecretRef\":\"secret://git-token\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalRequired").value(true));
        mockMvc.perform(as(post("/api/design/apps/appOne/package/deploy"),
                        "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(
                        "GOVERNANCE_APPROVAL_REQUIRED"));
        // Plaintext secret ref rejected.
        mockMvc.perform(as(put(gov + "/policy"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"gitSecretRef\":\"plain-value\"}"))
                .andExpect(status().isBadRequest());

        // Submit by alice; self-approve blocked; bob approves+deploys.
        String submitted = mockMvc.perform(as(post(gov + "/approvals"),
                        "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"release 1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.diff[0].key").value("caseSeq"))
                .andReturn().getResponse().getContentAsString();
        long id = json(submitted).path("id").asLong();
        mockMvc.perform(as(post("/api/design/governance/approvals/" + id
                        + "/approve"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(
                        "GOVERNANCE_SELF_APPROVAL"));
        mockMvc.perform(as(post("/api/design/governance/approvals/" + id
                        + "/approve"), "bob", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"ok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEPLOYED"))
                .andExpect(jsonPath("$.packageVersion").isNumber());

        // Reject path needs reason and a different user.
        String second = mockMvc.perform(as(post(gov + "/approvals"),
                        "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long id2 = json(second).path("id").asLong();
        mockMvc.perform(as(post("/api/design/governance/approvals/" + id2
                        + "/reject"), "bob", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(post("/api/design/governance/approvals/" + id2
                        + "/reject"), "bob", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"not ready\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        // Git: commit, history, diff, change, commit, restore.
        String commit1 = mockMvc.perform(as(post(gov + "/git/commit"),
                        "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"snapshot 1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.files").value(1))
                .andReturn().getResponse().getContentAsString();
        String hash1 = json(commit1).path("commit").asText();
        mockMvc.perform(as(get(gov + "/git/history"), "alice", tenant,
                        READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].message").value("snapshot 1"));
        mockMvc.perform(as(get(gov + "/git/commits/" + hash1 + "/diff"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.files[1].path").value(
                        "models/sequence/caseSeq.json"));
        mockMvc.perform(as(put("/api/design/sequences/caseSeq"), "alice",
                        tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Changed\",\"start\":7}"))
                .andExpect(status().isOk());
        // Restore deploys snapshots: approvalRequired blocks it 409
        // (no bypass); turning the policy off lets it through.
        mockMvc.perform(as(post(gov + "/git/commits/" + hash1
                        + "/restore"), "alice", tenant, WRITE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(
                        "GOVERNANCE_APPROVAL_REQUIRED"));
        mockMvc.perform(as(put(gov + "/policy"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvalRequired\":false}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(gov + "/git/commits/" + hash1
                        + "/restore"), "alice", tenant, WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restored[0].key").value("caseSeq"))
                .andExpect(jsonPath("$.failed").isEmpty());
        mockMvc.perform(as(get("/api/design/sequences/caseSeq"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Case Sequence"));

        // Custom role: viewer can view, cannot edit/deploy/approve.
        mockMvc.perform(as(post(gov + "/roles"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"viewer\",\"name\":\"Viewer\","
                                + "\"permissions\":[\"view\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(gov + "/roles"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"approver\",\"name\":\"Approver\","
                                + "\"permissions\":[\"view\",\"approve\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(gov + "/roles/assignments"), "alice",
                        tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleKey\":\"viewer\","
                                + "\"subjectType\":\"user\","
                                + "\"subjectKey\":\"carol\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(gov + "/roles/assignments"), "alice",
                        tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleKey\":\"approver\","
                                + "\"subjectType\":\"user\","
                                + "\"subjectKey\":\"bob\"}"))
                .andExpect(status().isOk());
        // Carol (global write group, app view-only): edit blocked 403.
        mockMvc.perform(as(post("/api/design/models"), "carol", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"caseSeq\",\"name\":\"X\","
                                + "\"type\":\"sequence\","
                                + "\"workspaceKey\":\"ws\","
                                + "\"appKey\":\"appOne\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(get(gov + "/roles"), "carol", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.myPermissions[0]").value("view"));
        // Dave has no assignment: view blocked (fail-closed).
        mockMvc.perform(as(get("/api/design/models?appKey=appOne"),
                        "dave", tenant, READ))
                .andExpect(status().isForbidden());
        // Global admin keeps full access.
        mockMvc.perform(as(get("/api/design/models?appKey=appOne"),
                        "root", tenant, "admin"))
                .andExpect(status().isOk());
        // Tenant isolation: other tenant sees 404.
        mockMvc.perform(as(get(gov + "/policy"), "alice",
                        tenant + "-other", READ))
                .andExpect(status().isNotFound());
        // No design permission at all: 403.
        mockMvc.perform(as(get(gov + "/policy"), "mallory", tenant,
                        "viewers"))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(delete(gov + "/roles/viewer"), "alice",
                        tenant, WRITE))
                .andExpect(status().isOk());
        // Last app admin cannot be deleted/downgraded, not even by
        // a global admin (assign another admin first).
        mockMvc.perform(as(delete(gov + "/roles/appAdmin"), "alice",
                        tenant, WRITE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(
                        "GOVERNANCE_CONFLICT"));
        mockMvc.perform(as(delete(gov + "/roles/appAdmin"), "root",
                        tenant, "admin"))
                .andExpect(status().isConflict());
        mockMvc.perform(as(post(gov + "/roles"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"appAdmin\","
                                + "\"permissions\":[\"view\"]}"))
                .andExpect(status().isConflict());
    }

    @Test
    void approvalPolicyOffKeepsDirectDeploy() throws Exception {
        String tenant = fixture();
        mockMvc.perform(as(post("/api/design/apps/appOne/package/deploy"),
                        "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void commentsApproversScopeOverviewBranchAndPull() throws Exception {
        String tenant = fixture();
        String gov = "/api/design/governance/apps/appOne";
        // Bob comments/approves and carol probes the approver list:
        // both need the app approve permission explicitly now.
        grantRole(tenant, "approver", "[\"view\",\"approve\"]",
                "user", "bob");
        grantRole(tenant, "approver", "[\"view\",\"approve\"]",
                "user", "carol");

        // Approver config: only bob (user) or release-managers (group).
        mockMvc.perform(as(put(gov + "/policy"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvalRequired\":true,"
                                + "\"approverUsers\":[\"bob\"],"
                                + "\"approverGroups\":"
                                + "[\"release-managers\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approverUsers[0]").value("bob"))
                .andExpect(jsonPath("$.approverGroups[0]")
                        .value("release-managers"));

        String submitted = mockMvc.perform(as(post(gov + "/approvals"),
                        "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"release 2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overview.added").value(
                        org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.overview.models[0].modelChange")
                        .value("added"))
                .andReturn().getResponse().getContentAsString();
        long id = json(submitted).path("id").asLong();
        String approval = "/api/design/governance/approvals/" + id;

        // Discussion: requester + approver comment, audited list.
        mockMvc.perform(as(post(approval + "/comments"), "alice",
                        tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"please review\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.author").value("alice"));
        mockMvc.perform(as(post(approval + "/comments"), "bob", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"checking\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(approval + "/comments"), "bob", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"  \"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(get(approval + "/comments"), "alice", tenant,
                        READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].body").value("checking"));
        mockMvc.perform(as(get(approval), "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commentCount").value(2))
                .andExpect(jsonPath("$.comments[0].author")
                        .value("alice"));

        // Outstanding vs historic filter.
        mockMvc.perform(as(get(gov + "/approvals?scope=outstanding"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(as(get(gov + "/approvals?scope=historic"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(as(get(gov + "/approvals?scope=bogus"), "alice",
                        tenant, READ))
                .andExpect(status().isBadRequest());

        // Non-configured approver blocked; configured bob deploys.
        mockMvc.perform(as(post(approval + "/approve"), "carol", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(
                        "GOVERNANCE_NOT_APPROVER"));
        mockMvc.perform(as(post(approval + "/approve"), "bob", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEPLOYED"));
        mockMvc.perform(as(get(gov + "/approvals?scope=historic"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(as(get(gov + "/approvals?scope=outstanding"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Git branches: list, create+switch, switch back, validation.
        mockMvc.perform(as(post(gov + "/git/commit"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"base\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(get(gov + "/git/branches"), "alice", tenant,
                        READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current").value("main"))
                .andExpect(jsonPath("$.branches[0].name").value("main"));
        mockMvc.perform(as(post(gov + "/git/branches"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"feature/x\","
                                + "\"create\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current").value("feature/x"));
        mockMvc.perform(as(post(gov + "/git/branches"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"main\",\"create\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current").value("main"));
        mockMvc.perform(as(post(gov + "/git/branches"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"nope\",\"create\":false}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(post(gov + "/git/branches"), "alice", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"../evil\",\"create\":true}"))
                .andExpect(status().isBadRequest());

        // Local-path remote outside the allowed dir: fail-closed 400.
        java.nio.file.Path outside = java.nio.file.Files
                .createTempDirectory("gov-remote-outside-")
                .resolve("remote.git");
        mockMvc.perform(as(put(gov + "/policy"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"gitRemoteUrl\":\"" + outside
                                + "\",\"gitBranch\":\"main\"}"))
                .andExpect(status().isBadRequest());
        // Pull from a real local-path remote (under the allowed dir)
        // with a newer commit.
        java.nio.file.Path allowedDir = java.nio.file.Path.of(
                "/tmp/flowable-governance-test-remotes");
        java.nio.file.Path tenantDir = allowedDir.resolve(tenant);
        java.nio.file.Files.createDirectories(tenantDir);
        java.nio.file.Path remote = java.nio.file.Files
                .createTempDirectory(tenantDir, "gov-remote-")
                .resolve("remote.git");
        git(null, "init", "--bare", "-b", "main", remote.toString());
        mockMvc.perform(as(put(gov + "/policy"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"gitRemoteUrl\":\"" + remote
                                + "\",\"gitBranch\":\"main\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(gov + "/git/push"), "alice", tenant,
                        WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUSHED"));
        // Pull deploys snapshots: approvalRequired blocks it 409.
        mockMvc.perform(as(post(gov + "/git/pull"), "alice", tenant,
                        WRITE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(
                        "GOVERNANCE_APPROVAL_REQUIRED"));
        mockMvc.perform(as(put(gov + "/policy"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvalRequired\":false}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(gov + "/git/pull"), "alice", tenant,
                        WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP_TO_DATE"));
        java.nio.file.Path clone = java.nio.file.Files
                .createTempDirectory("gov-clone-").resolve("clone");
        git(null, "clone", remote.toString(), clone.toString());
        java.nio.file.Path modelFile = clone.resolve(
                "models/sequence/caseSeq.json");
        String content = java.nio.file.Files.readString(modelFile);
        java.nio.file.Files.writeString(modelFile,
                content.replace("Case Seq", "Pulled Name"));
        git(clone, "add", "-A");
        git(clone, "-c", "user.name=bob", "-c", "user.email=bob@local",
                "commit", "-m", "rename from remote");
        git(clone, "push", "origin", "HEAD:main");
        mockMvc.perform(as(post(gov + "/git/pull"), "alice", tenant,
                        WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PULLED"))
                .andExpect(jsonPath("$.restored").value(1));
        mockMvc.perform(as(get("/api/design/sequences/caseSeq"),
                        "alice", tenant, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Pulled Name"));

        // https pull stays BLOCKED (no credential injection).
        mockMvc.perform(as(put(gov + "/policy"), "alice", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"gitRemoteUrl\":"
                                + "\"https://example.com/repo.git\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post(gov + "/git/pull"), "alice", tenant,
                        WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"));
    }

    /**
     * Fail-closed actor matrix (2026-12-23): owner / assigned /
     * write-unassigned / read-unassigned / empty-groups /
     * global-admin / other-tenant, plus list-filter audit spam.
     */
    @Test
    void failClosedActorMatrixAndListAudit() throws Exception {
        String tenant = fixture();
        String gov = "/api/design/governance/apps/appOne";
        grantRole(tenant, "viewer", "[\"view\"]", "user", "carol");

        // Assigned viewer: view yes, admin verbs no.
        mockMvc.perform(as(get(gov + "/policy"), "carol", tenant,
                        READ))
                .andExpect(status().isOk());
        mockMvc.perform(as(put(gov + "/policy"), "carol", tenant,
                        WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approvalRequired\":true}"))
                .andExpect(status().isForbidden());

        // Write-unassigned: nothing, app hidden from list.
        mockMvc.perform(as(get(gov + "/policy"), "dave", tenant,
                        WRITE))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(
                        "GOVERNANCE_FORBIDDEN"));
        mockMvc.perform(as(get(gov + "/roles"), "dave", tenant,
                        WRITE))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(post(
                        "/api/design/apps/appOne/package/deploy"),
                        "dave", tenant, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceKey\":\"ws\"}"))
                .andExpect(status().isForbidden());
        String daveList = mockMvc.perform(as(get("/api/design/apps"),
                        "dave", tenant, WRITE))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(daveList).doesNotContain("appOne");
        mockMvc.perform(as(get("/api/design/apps/appOne"), "dave",
                        tenant, WRITE))
                .andExpect(status().isForbidden());

        // Read-unassigned: same, through the read gate.
        String erinList = mockMvc.perform(as(get("/api/design/apps"),
                        "erin", tenant, READ))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(erinList).doesNotContain("appOne");
        mockMvc.perform(as(get("/api/design/apps/appOne"), "erin",
                        tenant, READ))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(get("/api/design/models?appKey=appOne"),
                        "erin", tenant, READ))
                .andExpect(status().isForbidden());

        // Empty groups: global gate 403, no dev-mode bypass.
        mockMvc.perform(get(gov + "/policy")
                        .header("X-User", "frank")
                        .header("X-Tenant", tenant))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/design/apps")
                        .header("X-User", "frank")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", ""))
                .andExpect(status().isForbidden());

        // Global admin: full access without assignment.
        mockMvc.perform(as(get(gov + "/policy"), "root", tenant,
                        "admin"))
                .andExpect(status().isOk());
        mockMvc.perform(as(get(gov + "/roles"), "root", tenant,
                        "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.myPermissions.length()")
                        .value(5));

        // Other tenant: 404, app not listed.
        mockMvc.perform(as(get(gov + "/policy"), "alice",
                        tenant + "-other", READ))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/design/apps/appOne"), "alice",
                        tenant + "-other", READ))
                .andExpect(status().isNotFound());
        String otherList = mockMvc.perform(as(get("/api/design/apps"),
                        "alice", tenant + "-other", READ))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(otherList).doesNotContain("appOne");

        // List filtering writes no DENY audit rows; direct access
        // writes exactly the audited denial.
        long deniedBefore = auditCount(tenant,
                "app-permission.denied");
        mockMvc.perform(as(get("/api/design/apps"), "dave", tenant,
                        WRITE))
                .andExpect(status().isOk());
        mockMvc.perform(as(get("/api/design/models"), "dave", tenant,
                        WRITE))
                .andExpect(status().isOk());
        assertThat(auditCount(tenant, "app-permission.denied"))
                .isEqualTo(deniedBefore);
        mockMvc.perform(as(get(gov + "/policy"), "dave", tenant,
                        WRITE))
                .andExpect(status().isForbidden());
        assertThat(auditCount(tenant, "app-permission.denied"))
                .isEqualTo(deniedBefore + 1);
    }

    /** Importing a brand-new app makes the importer owner. */
    @Test
    void importNewAppBootstrapsImporterAsOwner() throws Exception {
        String source = fixture();
        byte[] zip = mockMvc.perform(as(
                        get("/api/design/apps/appOne/package/export"),
                        "alice", source, WRITE))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray();
        String target = "gov-imp-" + UUID.randomUUID().toString()
                .substring(0, 8);
        mockMvc.perform(as(multipart(
                        "/api/design/apps/package/import")
                        .file(new org.springframework.mock.web
                                .MockMultipartFile("file", "appOne.zip",
                                        "application/zip", zip))
                        .param("overwrite", "false"),
                        "bob", target, WRITE))
                .andExpect(status().isOk());
        mockMvc.perform(as(get(
                        "/api/design/governance/apps/appOne/roles"),
                        "bob", target, READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.myPermissions.length()")
                        .value(5))
                .andExpect(jsonPath("$.assignments[0].subjectKey")
                        .value("bob"))
                .andExpect(jsonPath("$.assignments[0].roleKey")
                        .value("appAdmin"));
        // Another write user in the target tenant gets nothing.
        mockMvc.perform(as(get(
                        "/api/design/governance/apps/appOne/policy"),
                        "alice", target, WRITE))
                .andExpect(status().isForbidden());
        assertThat(auditCount(target, "app.bootstrap.owner"))
                .isEqualTo(1);
    }

    private void git(java.nio.file.Path dir, String... args)
            throws Exception {
        java.util.List<String> command = new java.util.ArrayList<>(
                java.util.List.of("git"));
        if (dir != null) {
            command.add("-C");
            command.add(dir.toString());
        }
        command.addAll(java.util.List.of(args));
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(out).isEqualTo(0);
    }
}
