package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
 */
@SpringBootTest(properties =
        "spike.governance.git-dir=/tmp/flowable-governance-test-git")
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
                                + "\"gitSecretRef\":\"secret://git/token\"}"))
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
        // Dave has no assignment: view blocked once assignments exist.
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
}
