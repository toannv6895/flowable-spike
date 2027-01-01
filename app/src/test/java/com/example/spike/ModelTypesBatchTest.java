package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.flowable.engine.TaskService;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Model types đợt 1 (action/query/security/sequence) backend:
 * authoring CRUD/versioned deploy/409/tenant-404, sequence
 * format/max/cycle + CMMN allocation, security 61-permission matrix
 * + parent flags + legacy fallback + Work enforcement, action bots
 * start/cancel/unsupported + menu availability, query safe-subset
 * execution over real cases, and app-package order/rollback.
 */
// Governance fail-closed fixture: explicit designer-group legacy
// owner opt-in + isolated DB (shipped default is group:admin).
@SpringBootTest(properties = {"spike.form.files.directory=target/test-content-files",
        "spike.governance.legacy-app-owner=group:access-modeling-write",
        "spring.datasource.url=jdbc:h2:mem:govfix-modeltypes1;DB_CLOSE_DELAY=-1"})
class ModelTypesBatchTest {

    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";
    private static final String READER = "access-forms,access-design";
    private static final String WORK = "access-forms";

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private TaskService taskService;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "mt1-" + System.nanoTime();
    private final String otherTenant = "mt1-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return as(builder, "olivia", groups, tenant);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups, String tenantId) {
        return builder.header("X-User", user).header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    private JsonNode performOk(
            AbstractMockHttpServletRequestBuilder builder)
            throws Exception {
        return json(mvc.perform(builder).andExpect(status().isOk())
                .andReturn());
    }

    private JsonNode putJson(String path, String groups, String body)
            throws Exception {
        return performOk(as(put(path), groups)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode postJson(String path, String user, String groups,
                              String body) throws Exception {
        return performOk(as(post(path), user, groups, tenant)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void saveCmmn(String key, String casePropsJson)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "cmmn");
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree("""
                {"nodes":[{"id":"main","type":"humanTask",
                           "props":{"assignee":"olivia"}}],
                 "edges":[],"sentries":[],"caseProps":%s}
                """.formatted(casePropsJson)));
        body.put("xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="%s">
                    <cmmn:casePlanModel id="plan" name="Plan" autoComplete="true">
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:humanTask id="main" name="Main" flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key, key));
        performOk(as(post("/api/modeling/definitions"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    /** Deploy is deliberate and separate from start: deploy first. */
    private void deployCmmn(String key) throws Exception {
        postJson("/api/modeling/definitions/cmmn/" + key + "/deploy",
                "olivia", DESIGNER, "{}");
    }

    /**
     * Assigns a model to an app. Saving via the modeling/form API
     * already registers it (registry v1, default app), so the move
     * must carry the version read back (§7.3/§7.5), never a blind
     * overwrite; a not-yet-registered model reads back as 0.
     */
    private void assignModel(String type, String key,
                             String workspaceKey, String appKey)
            throws Exception {
        MvcResult existing = mvc.perform(as(
                get("/api/design/models/" + key).param("type", type),
                DESIGNER)).andReturn();
        int expectedVersion = existing.getResponse().getStatus() == 200
                ? json(existing).path("version").asInt() : 0;
        performOk(as(post("/api/design/models"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"%s","name":"%s","type":"%s",
                         "workspaceKey":"%s","appKey":"%s",
                         "refKey":"%s","expectedVersion":%d}
                        """.formatted(key, key, type, workspaceKey,
                        appKey, key, expectedVersion)));
    }

    private JsonNode startCase(String key, String variablesJson)
            throws Exception {
        return postJson("/api/modeling/definitions/cmmn/" + key + "/start",
                "olivia", DESIGNER,
                "{\"variables\":" + variablesJson + "}");
    }

    // --- sequence ---

    @Test
    void sequenceModelFormatCycleExhaustedAndTenantIsolation()
            throws Exception {
        JsonNode v1 = putJson(
                "/api/platform-api/sequence-models/approvalSeq", DESIGNER,
                """
                {"name":"Approval Sequence","start":1,"increment":1,
                 "max":3,"cycle":true,
                 "format":{"digits":3,"prefix":"Approval-"}}
                """);
        assertThat(v1.path("version").asInt()).isEqualTo(1);
        assertThat(v1.path("format").path("prefix").asText())
                .isEqualTo("Approval-");
        assertThat(v1.path("currentValue").asLong()).isEqualTo(1);

        JsonNode first = postJson(
                "/api/platform-api/sequence-models/approvalSeq/next",
                "olivia", READER, "{}");
        assertThat(first.path("formattedValue").asText())
                .isEqualTo("Approval-001");
        assertThat(first.path("value").asLong()).isEqualTo(1);

        // Redefine keeps the counter, bumps the version.
        JsonNode v2 = putJson(
                "/api/platform-api/sequence-models/approvalSeq", DESIGNER,
                "{\"name\":\"Approval Sequence v2\"}");
        assertThat(v2.path("version").asInt()).isEqualTo(2);
        assertThat(v2.path("currentValue").asLong()).isEqualTo(2);
        assertThat(v2.path("max").asLong()).isEqualTo(3);

        JsonNode batch = postJson(
                "/api/platform-api/sequence-models/approvalSeq/next",
                "olivia", READER, "{\"count\":3}");
        assertThat(batch.path("formattedValues").toString())
                .contains("Approval-002", "Approval-003",
                        "Approval-001");
        assertThat(batch.path("nextValue").asLong()).isEqualTo(2);

        // Exhausted without cycle: clear 422, counter does not move.
        putJson("/api/platform-api/sequence-models/noCycleSeq", DESIGNER,
                """
                {"name":"No Cycle","start":1,"increment":1,"max":2,
                 "cycle":false,"format":{"digits":2,"prefix":"N-"}}
                """);
        postJson("/api/platform-api/sequence-models/noCycleSeq/next",
                "olivia", READER, "{}");
        JsonNode second = postJson(
                "/api/platform-api/sequence-models/noCycleSeq/next",
                "olivia", READER, "{}");
        assertThat(second.path("formattedValue").asText())
                .isEqualTo("N-02");
        mvc.perform(as(post(
                        "/api/platform-api/sequence-models/noCycleSeq/next"),
                        READER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("DESIGN_SEQUENCE_EXHAUSTED"));

        // Legacy registry API accepts the model fields too.
        JsonNode legacy = performOk(as(post("/api/design/sequences"),
                DESIGNER).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"legacySeq","startValue":10,
                         "incrementBy":5,"max":20,"cycle":false,
                         "format":{"digits":4,"prefix":"L-"}}
                        """));
        assertThat(legacy.path("start").asLong()).isEqualTo(10);
        JsonNode legacyNext = postJson(
                "/api/design/sequences/legacySeq/next", "olivia", READER,
                "{}");
        assertThat(legacyNext.path("formattedValue").asText())
                .isEqualTo("L-0010");

        // Tenant isolation + design write gate.
        mvc.perform(as(get("/api/platform-api/sequence-models/approvalSeq"),
                        "olivia", DESIGNER, otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(put("/api/platform-api/sequence-models/readerSeq"),
                        READER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Nope\"}"))
                .andExpect(status().isForbidden());

        // Seed present; deleting it sticks (no re-seed), revive works.
        JsonNode list = performOk(
                as(get("/api/platform-api/sequence-models"), READER));
        assertThat(list.path("items").toString())
                .contains("caseSequence");
        mvc.perform(as(delete(
                        "/api/platform-api/sequence-models/caseSequence"),
                        DESIGNER))
                .andExpect(status().isNoContent());
        JsonNode afterDelete = performOk(
                as(get("/api/platform-api/sequence-models"), READER));
        assertThat(afterDelete.path("items").toString())
                .doesNotContain("caseSequence");
        putJson("/api/platform-api/sequence-models/caseSequence",
                DESIGNER, "{\"name\":\"Case Sequence\",\"start\":1}");
    }

    @Test
    void cmmnStartAllocatesSequenceAndUndefinedBlocks()
            throws Exception {
        putJson("/api/platform-api/sequence-models/loanSeq", DESIGNER,
                """
                {"name":"Loan Seq","start":1,"increment":1,"max":9999,
                 "cycle":true,"format":{"digits":4,"prefix":"Case-"}}
                """);
        // Observed demo shape: casesequence:{key} + variable name.
        saveCmmn("seqCase", """
                {"casesequence":{"id":"importId_loanSeq","key":"loanSeq"},
                 "casesequencevariablename":"approvalId"}
                """);
        deployCmmn("seqCase");
        JsonNode started = startCase("seqCase", "{}");
        assertThat(started.path("sequenceValue").asText())
                .isEqualTo("Case-0001");
        assertThat(started.path("businessKey").asText())
                .isEqualTo("Case-0001");
        String caseId = started.path("caseInstanceId").asText();
        // Case variables are Work data: design-read alone is 403,
        // modeling-write (DESIGNER) may read the case view.
        JsonNode view = performOk(
                as(get("/api/modeling/cases/" + caseId + "/view"),
                        DESIGNER));
        assertThat(view.path("variables").path("approvalId").asText())
                .isEqualTo("Case-0001");
        assertThat(view.path("businessKey").asText())
                .isEqualTo("Case-0001");

        JsonNode second = startCase("seqCase",
                "{\"businessKey\":\"CUSTOM-1\"}");
        assertThat(second.path("sequenceValue").asText())
                .isEqualTo("Case-0002");
        assertThat(second.path("businessKey").asText())
                .isEqualTo("CUSTOM-1");

        // Undefined sequence fails closed.
        saveCmmn("undefSeqCase",
                "{\"sequenceKey\":\"missingSeq\"}");
        deployCmmn("undefSeqCase");
        mvc.perform(as(post(
                        "/api/modeling/definitions/cmmn/undefSeqCase/start"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("DESIGN_SEQUENCE_UNDEFINED"));

        // Referenced sequence cannot be deleted.
        mvc.perform(as(delete(
                        "/api/platform-api/sequence-models/loanSeq"),
                        DESIGNER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("DESIGN_MODEL_IN_USE"));
    }

    // --- security ---

    private String matrixEntry(String key, boolean owner,
                               boolean assignee, boolean candidate,
                               boolean participant, boolean watcher) {
        return """
                {"key":"%s","definition":{"label":"%s",
                 "permissionValues":{"owner":%s,"assignee":%s,
                  "candidate":%s,"participant":%s,"watcher":%s}}}
                """.formatted(key, key, owner, assignee, candidate,
                participant, watcher);
    }

    private JsonNode evaluate(String policyKey, String permission,
                              String user, String resourceJson)
            throws Exception {
        return postJson("/api/design/security-policies/evaluate", user,
                READER, """
                        {"policyKey":"%s","permission":"%s",
                         "resource":%s}
                        """.formatted(policyKey, permission,
                        resourceJson));
    }

    @Test
    void securityMatrixParentFlagsAndLegacyFallback() throws Exception {
        String mappings = String.join(",",
                matrixEntry("case.view", true, true, true, true, true),
                matrixEntry("case.document.create",
                        true, false, false, false, false),
                matrixEntry("task.view", true, true, true, true, true),
                matrixEntry("task.document.create",
                        true, true, false, false, false),
                matrixEntry("task.comment.create",
                        true, true, false, true, false),
                matrixEntry("task.complete",
                        true, false, false, false, false));
        JsonNode policy = putJson(
                "/api/platform-api/security-models/loanPolicy", DESIGNER,
                """
                {"name":"Loan Policy","type":"security",
                 "validateWritePermissionInParent":true,
                 "permissionMappings":[%s]}
                """.formatted(mappings));
        assertThat(policy.path("version").asInt()).isEqualTo(1);
        assertThat(policy.path("permissionMappings").size())
                .isEqualTo(6);
        assertThat(policy.path("validateWritePermissionInParent")
                .asBoolean()).isTrue();

        String resource = """
                {"resourceType":"task","resourceId":"t1",
                 "owner":"alice","assignee":"bob",
                 "candidateUsers":["carol"],"candidateGroups":[],
                 "participants":["pat"],"watchers":["wendy"],
                 "initiator":"alice","variables":{},
                 "parent":{"resourceType":"case","resourceId":"c1",
                  "owner":"alice","assignee":null,
                  "candidateUsers":[],"candidateGroups":[],
                  "participants":[],"watchers":[],
                  "initiator":"alice"}}
                """;
        // Owner passes task + parent.
        assertThat(evaluate("loanPolicy", "task.document.create",
                "alice", resource).path("allowed").asBoolean()).isTrue();
        // Assignee passes the task matrix but not the parent case
        // document.create (validate write in parent).
        JsonNode bob = evaluate("loanPolicy", "task.document.create",
                "bob", resource);
        assertThat(bob.path("allowed").asBoolean()).isFalse();
        assertThat(bob.path("reason").asText()).contains("parent");
        // Participant cannot create documents, can comment (parent
        // case.comment.create is not in the matrix -> denied too).
        assertThat(evaluate("loanPolicy", "task.document.create",
                "pat", resource).path("allowed").asBoolean()).isFalse();
        // Watcher views.
        assertThat(evaluate("loanPolicy", "task.view", "wendy",
                resource).path("allowed").asBoolean()).isTrue();
        // Permission missing from the matrix denies (fail-closed).
        assertThat(evaluate("loanPolicy", "task.delete", "alice",
                resource).path("allowed").asBoolean()).isFalse();

        // Invalid matrix entries are rejected at deploy.
        mvc.perform(as(put(
                        "/api/platform-api/security-models/badPolicy"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Bad","permissionMappings":[
                                 {"key":"task.fly","definition":{
                                  "permissionValues":{"owner":true}}}]}
                                """))
                .andExpect(status().isBadRequest());
        mvc.perform(as(put(
                        "/api/platform-api/security-models/badPolicy2"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Bad","permissionMappings":[
                                 {"key":"task.view","definition":{
                                  "permissionValues":{"boss":true}}}]}
                                """))
                .andExpect(status().isBadRequest());

        // Legacy policy (no matrix): fine permission falls back to
        // the coarse action, exactly as before.
        putJson("/api/platform-api/security-models/legacyPolicy",
                DESIGNER,
                "{\"name\":\"Legacy\",\"allowedGroups\":[\"reviewers\"]}");
        JsonNode legacyOk = postJson(
                "/api/design/security-policies/evaluate", "ruth",
                READER + ",reviewers", """
                        {"policyKey":"legacyPolicy",
                         "permission":"task.complete",
                         "resource":{"resourceType":"task"}}
                        """);
        assertThat(legacyOk.path("allowed").asBoolean()).isTrue();
        assertThat(evaluate("legacyPolicy", "task.complete", "outsider",
                "{\"resourceType\":\"task\"}").path("allowed")
                .asBoolean()).isFalse();

        // Matrix + legacy groups: the matrix decides fine
        // permissions; legacy must not open what the matrix denies.
        putJson("/api/platform-api/security-models/mixedPolicy", DESIGNER,
                """
                {"name":"Mixed","allowedGroups":["reviewers"],
                 "permissionMappings":[%s]}
                """.formatted(matrixEntry("task.complete",
                        true, false, false, false, false)));
        JsonNode mixed = postJson(
                "/api/design/security-policies/evaluate", "ruth",
                READER + ",reviewers", """
                        {"policyKey":"mixedPolicy",
                         "permission":"task.complete",
                         "resource":{"resourceType":"task",
                                     "owner":"alice","initiator":"alice"}}
                        """);
        assertThat(mixed.path("allowed").asBoolean()).isFalse();
        assertThat(evaluate("mixedPolicy", "task.complete", "alice",
                """
                {"resourceType":"task","owner":"alice",
                 "initiator":"alice"}
                """).path("allowed").asBoolean()).isTrue();

        // Undefined policy still 422; other tenant 404.
        mvc.perform(as(post("/api/design/security-policies/evaluate"),
                        READER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"policyKey":"noSuchPolicy",
                                 "permission":"task.view",
                                 "resource":{"resourceType":"task"}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("DESIGN_SECURITY_POLICY_UNDEFINED"));
        mvc.perform(as(get(
                        "/api/platform-api/security-models/loanPolicy"),
                        "olivia", DESIGNER, otherTenant))
                .andExpect(status().isNotFound());

        // Seed policy carries the full 61-permission matrix.
        JsonNode seed = performOk(as(get(
                "/api/platform-api/security-models/defaultSecurityPolicy"),
                READER));
        assertThat(seed.path("permissionMappings").size())
                .isEqualTo(61);

        // Referenced policy cannot be deleted.
        saveCmmn("policyCase",
                "{\"securityPolicyKey\":\"loanPolicy\"}");
        mvc.perform(as(delete(
                        "/api/platform-api/security-models/loanPolicy"),
                        DESIGNER))
                .andExpect(status().isConflict());
    }

    @Test
    void securityMatrixEnforcedInWork() throws Exception {
        String mappings = String.join(",",
                matrixEntry("task.view", true, true, true, true, true),
                matrixEntry("task.comment.view",
                        true, true, true, true, true),
                matrixEntry("task.document.view",
                        true, true, true, true, true),
                matrixEntry("task.comment.create",
                        true, true, false, true, false),
                matrixEntry("task.document.create",
                        true, false, false, false, false),
                matrixEntry("task.claim",
                        true, true, true, false, false));
        putJson("/api/platform-api/security-models/workPolicy", DESIGNER,
                """
                {"name":"Work Policy","permissionMappings":[%s]}
                """.formatted(mappings));
        Task task = taskService.newTask();
        task.setName("matrix-task-" + System.nanoTime());
        task.setTenantId(tenant);
        task.setOwner("alice");
        taskService.saveTask(task);
        taskService.addCandidateUser(task.getId(), "carol");
        taskService.addUserIdentityLink(task.getId(), "pat",
                IdentityLinkType.PARTICIPANT);
        taskService.setVariable(task.getId(), "securityPolicyKey",
                "workPolicy");
        try {
            // Candidate sees the task and her fine permissions.
            JsonNode detail = performOk(as(
                    get("/api/work/tasks/" + task.getId()),
                    "carol", WORK, tenant));
            assertThat(detail.path("permissions").toString())
                    .contains("task.view", "task.claim")
                    .doesNotContain("task.document.create");
            // Candidate cannot comment or add documents.
            mvc.perform(as(post("/api/work/tasks/" + task.getId()
                                    + "/comments"),
                            "carol", WORK, tenant)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"message\":\"hi\"}"))
                    .andExpect(status().isForbidden());
            // Participant comments, but documents stay owner-only.
            postJson("/api/work/tasks/" + task.getId() + "/comments",
                    "pat", WORK, "{\"message\":\"ok\"}");
            mvc.perform(as(post("/api/work/tasks/" + task.getId()
                                    + "/documents"),
                            "pat", WORK, tenant)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"name":"note.txt",
                                     "contentBase64":"aGk=",
                                     "contentType":"text/plain"}
                                    """))
                    .andExpect(status().isForbidden());
            postJson("/api/work/tasks/" + task.getId() + "/documents",
                    "alice", WORK, """
                            {"name":"note.txt","contentBase64":"aGk=",
                             "contentType":"text/plain"}
                            """);
            // Outsider: hidden from inbox, detail forbidden.
            JsonNode outsiderList = performOk(
                    as(get("/api/work/tasks"), "outsider", WORK, tenant));
            assertThat(outsiderList.toString())
                    .doesNotContain(task.getId());
            mvc.perform(as(get("/api/work/tasks/" + task.getId()),
                            "outsider", WORK, tenant))
                    .andExpect(status().isForbidden());
            // Candidate claims (task.claim matrix).
            JsonNode claimed = postJson(
                    "/api/work/tasks/" + task.getId() + "/claim",
                    "carol", WORK, "{}");
            assertThat(claimed.path("assignee").asText())
                    .isEqualTo("carol");
        } finally {
            taskService.deleteTask(task.getId(), true);
        }
    }

    // --- action ---

    @Test
    void actionBotsMenuAndUnsupported() throws Exception {
        saveCmmn("actionCase", "{}");
        deployCmmn("actionCase");
        putJson("/api/platform-api/action-models/createCaseAction",
                DESIGNER, """
                        {"name":"Create Case",
                         "botKey":"cmmn-start-case-instance-bot",
                         "signalName":"actionCase",
                         "form":{"key":"someForm"},"icon":"zap",
                         "ignoreConfirmationMessage":false,
                         "channels":["menu"],"global":false}
                        """);
        putJson("/api/platform-api/action-models/cancelAction",
                DESIGNER, """
                        {"name":"Cancel Case",
                         "botKey":"cmmn-cancel-case-bot",
                         "scopeType":"cmmn","mappedStates":["ACTIVE"],
                         "channels":["quick-menu"],"global":true,
                         "permissionGroups":["case-managers"],
                         "ignoreConfirmationMessage":false}
                        """);
        putJson("/api/platform-api/action-models/injectAction",
                DESIGNER, """
                        {"name":"Inject",
                         "botKey":"bpmn-inject-dynamic-subprocess-bot",
                         "signalName":"identityCheck","scopeType":"task",
                         "mappedTypes":["review"],"channels":["menu"],
                         "global":true}
                        """);
        putJson("/api/platform-api/action-models/customAction",
                DESIGNER, """
                        {"name":"Custom","botKey":"my-custom-bot",
                         "ignoreConfirmationMessage":true}
                        """);

        // Start-case bot with form values.
        JsonNode created = postJson(
                "/api/platform-api/action-models/createCaseAction/execute",
                "olivia", WORK,
                "{\"formValues\":{\"customerName\":\"Alice\"}}");
        String caseId = created.path("caseInstanceId").asText();
        assertThat(caseId).isNotBlank();
        assertThat(created.path("executed").asBoolean()).isTrue();

        // Menu on the case: cancel for managers, not for others,
        // and the app-level create action is not an instance entry.
        JsonNode menu = performOk(as(get("/api/work/actions")
                        .param("scopeType", "cmmn")
                        .param("scopeId", caseId)
                        .param("channel", "quick-menu"),
                "mary", WORK + ",case-managers", tenant));
        assertThat(menu.path("items").toString())
                .contains("cancelAction")
                .doesNotContain("createCaseAction");
        JsonNode menuNoManager = performOk(as(get("/api/work/actions")
                        .param("scopeType", "cmmn")
                        .param("scopeId", caseId)
                        .param("channel", "quick-menu"),
                "olivia", WORK, tenant));
        assertThat(menuNoManager.path("items").toString())
                .doesNotContain("cancelAction");

        // Execute enforces permissionGroups too.
        mvc.perform(as(post(
                        "/api/platform-api/action-models/cancelAction/execute"),
                        "olivia", WORK, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"cmmn\",\"scopeId\":\""
                                + caseId + "\"}"))
                .andExpect(status().isForbidden());
        JsonNode cancelled = postJson(
                "/api/platform-api/action-models/cancelAction/execute",
                "mary", WORK + ",case-managers",
                "{\"scopeType\":\"cmmn\",\"scopeId\":\"" + caseId
                        + "\"}");
        assertThat(cancelled.path("terminated").asBoolean()).isTrue();

        // Unsupported bots: clear 422, never faked.
        mvc.perform(as(post(
                        "/api/platform-api/action-models/injectAction/execute"),
                        "olivia", WORK, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("ACTION_BOT_UNSUPPORTED"));
        mvc.perform(as(post(
                        "/api/platform-api/action-models/customAction/execute"),
                        "olivia", WORK, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("ACTION_BOT_UNSUPPORTED"));

        // Tenant isolation.
        mvc.perform(as(get(
                        "/api/platform-api/action-models/createCaseAction"),
                        "olivia", DESIGNER, otherTenant))
                .andExpect(status().isNotFound());

        // Form work-action component + kind action deploy; the
        // referenced action then cannot be deleted.
        performOk(as(put("/api/forms/actionRefForm"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"actionRefForm","name":"Ref form",
                         "components":[
                          {"id":"wa","type":"work-action",
                           "label":"Create",
                           "actiondefinitionkey":
                             {"id":"importId_createCaseAction",
                              "key":"createCaseAction"}},
                          {"id":"ab","type":"actionButton",
                           "label":"Create 2",
                           "action":{"kind":"action",
                                     "actionKey":"createCaseAction"}}],
                         "outcomes":[{"value":"submit","primary":true}]}
                        """));
        mvc.perform(as(delete(
                        "/api/platform-api/action-models/createCaseAction"),
                        DESIGNER))
                .andExpect(status().isConflict());
    }

    // --- query ---

    @Test
    void queryExecutionSubsetAndValidation() throws Exception {
        saveCmmn("queryCase", "{}");
        deployCmmn("queryCase");
        // Extractor is opt-in (default deny): allowlist the variables
        // the query template filters on before starting cases.
        putJson("/api/search/variable-extractors/case/queryCase",
                DESIGNER,
                "{\"variables\":[\"customerName\",\"urgencyFlag\","
                        + "\"businessStatus\"]}");
        JsonNode alice = startCase("queryCase", """
                {"customerName":"Alice Nguyen","urgencyFlag":true,
                 "businessStatus":"APPROVED"}
                """);
        startCase("queryCase", """
                {"customerName":"Bob Tran","urgencyFlag":false,
                 "businessStatus":"PENDING"}
                """);
        // Complete Alice's case so state filters see both sides.
        postJson("/api/modeling/cases/"
                        + alice.path("caseInstanceId").asText()
                        + "/terminate",
                "olivia", DESIGNER, "{}");

        String template = """
                <#ftl output_format="JSON">
                {"bool":{"must":[{"term":{"caseDefinitionKey":"queryCase"}}
                <#if businessStatus?has_content>,{"term":{"businessStatus":"${businessStatus?json_string}"}}</#if>
                <#if customerName?has_content>,{"nested":{"path":"variables","query":{"bool":{"must":[{"term":{"variables.name":"customerName"}},{"wildcard":{"variables.textValue":"*${customerName?json_string}*"}}]}}}}</#if>
                <#if urgencyFlag == "true">,{"nested":{"path":"variables","query":{"bool":{"must":[{"term":{"variables.name":"urgencyFlag"}},{"match":{"variables.booleanValue":true}}]}}}}</#if>
                <#if state == "completed">,{"exists":{"field":"endTime"}}</#if>
                ]<#if state == "active">,"must_not":[{"exists":{"field":"endTime"}}]</#if>}}
                """;
        Map<String, Object> queryBody = new LinkedHashMap<>();
        queryBody.put("name", "Query Case Query");
        queryBody.put("type", "template-query");
        queryBody.put("subType", "safe-query");
        queryBody.put("sourceIndex", "case-instances");
        queryBody.put("parameters", mapper.readTree("""
                {"state":{"type":"string","index":0,"mandatory":true},
                 "businessStatus":{"type":"string","index":1},
                 "customerName":{"type":"string","index":2},
                 "urgencyFlag":{"type":"boolean","index":3}}
                """));
        queryBody.put("templateFilter", template);
        putJson("/api/platform-api/query-models/caseQuery", DESIGNER,
                mapper.writeValueAsString(queryBody));

        JsonNode active = postJson(
                "/api/search/query-case-instances/query/caseQuery",
                "olivia", WORK,
                "{\"parameters\":{\"state\":\"active\","
                        + "\"customerName\":\"bob\"}}");
        assertThat(active.path("total").asInt()).isEqualTo(1);
        assertThat(active.path("data").get(0).path("variables")
                .path("customerName").asText()).isEqualTo("Bob Tran");

        JsonNode completed = postJson(
                "/api/search/query-work-instances/query/caseQuery",
                "olivia", WORK,
                "{\"parameters\":{\"state\":\"completed\","
                        + "\"urgencyFlag\":true}}");
        assertThat(completed.path("total").asInt()).isEqualTo(1);
        assertThat(completed.path("data").get(0).path("variables")
                .path("customerName").asText())
                .isEqualTo("Alice Nguyen");
        assertThat(completed.path("data").get(0).path("endTime")
                .isNull()).isFalse();

        JsonNode byStatus = postJson(
                "/api/search/query-case-instances/query/caseQuery",
                "olivia", WORK,
                "{\"parameters\":{\"state\":\"active\","
                        + "\"businessStatus\":\"APPROVED\"}}");
        assertThat(byStatus.path("total").asInt()).isZero();

        // Mandatory + type validation.
        mvc.perform(as(post(
                        "/api/search/query-case-instances/query/caseQuery"),
                        "olivia", WORK, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameters\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("QUERY_PARAMETER_INVALID"));
        mvc.perform(as(post(
                        "/api/search/query-case-instances/query/caseQuery"),
                        "olivia", WORK, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"parameters":{"state":"active",
                                               "urgencyFlag":"maybe"}}
                                """))
                .andExpect(status().isBadRequest());

        // Outside the whitelist subset: 422 at deploy.
        mvc.perform(as(put("/api/platform-api/query-models/badTemplate"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Bad","templateFilter":
                                 "<#assign x = 1>{\\"bool\\":{}}"}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("QUERY_TEMPLATE_UNSUPPORTED"));
        mvc.perform(as(put("/api/platform-api/query-models/badClause"),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Bad clause","templateFilter":
                                 "{\\"bool\\":{\\"must\\":[{\\"geo_distance\\":{\\"startTime\\":{\\"gte\\":\\"2026-01-01\\"}}}]}}"}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("QUERY_CLAUSE_UNSUPPORTED"));

        // Undeclared template parameter: empty + warning.
        putJson("/api/platform-api/query-models/countryQuery", DESIGNER,
                """
                {"name":"Country","parameters":{},
                 "templateFilter":"{\\"bool\\":{\\"must\\":[{\\"term\\":{\\"caseDefinitionKey\\":\\"queryCase\\"}}<#if country?has_content>,{\\"term\\":{\\"businessStatus\\":\\"${country?json_string}\\"}}</#if>]}}"}
                """);
        JsonNode country = postJson(
                "/api/search/query-case-instances/query/countryQuery",
                "olivia", WORK, "{\"parameters\":{}}");
        assertThat(country.path("warnings").toString())
                .contains("country");
        assertThat(country.path("total").asInt()).isEqualTo(2);

        // Tenant isolation on execute.
        mvc.perform(as(post(
                        "/api/search/query-case-instances/query/caseQuery"),
                        "olivia", WORK, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameters\":{\"state\":\"active\"}}"))
                .andExpect(status().isNotFound());

        // Referenced query cannot be deleted.
        performOk(as(post("/api/design/workspaces"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"key\":\"qws\",\"name\":\"WS\"}"));
        performOk(as(post("/api/design/apps"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"qapp","name":"App","workspaceKey":"qws"}
                        """));
        performOk(as(post("/api/design/models"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"qpage","name":"Q Page","type":"page",
                         "workspaceKey":"qws","appKey":"qapp",
                         "refKey":"qpage",
                         "content":"{\\"queryKey\\":\\"caseQuery\\"}"}
                        """));
        mvc.perform(as(delete("/api/platform-api/query-models/caseQuery"),
                        DESIGNER))
                .andExpect(status().isConflict());
    }

    // --- app package ---

    @Test
    void appPackageOrderAndSequenceRollbackNote() throws Exception {
        performOk(as(post("/api/design/workspaces"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"key\":\"pws\",\"name\":\"WS\"}"));
        performOk(as(post("/api/design/apps"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"papp","name":"App","workspaceKey":"pws"}
                        """));
        putJson("/api/platform-api/security-models/pkgPolicy", DESIGNER,
                """
                {"name":"Pkg Policy","permissionMappings":[%s]}
                """.formatted(matrixEntry("case.view",
                        true, true, true, true, true)));
        putJson("/api/platform-api/sequence-models/pkgSeq", DESIGNER,
                """
                {"name":"Pkg Seq","start":1,"increment":1,"max":999,
                 "cycle":true,"format":{"digits":3,"prefix":"P-"}}
                """);
        putJson("/api/platform-api/query-models/pkgQuery", DESIGNER,
                """
                {"name":"Pkg Query","parameters":{},
                 "templateFilter":"{\\"bool\\":{\\"must\\":[{\\"term\\":{\\"caseDefinitionKey\\":\\"pkgCase\\"}}]}}"}
                """);
        putJson("/api/platform-api/action-models/pkgAction", DESIGNER,
                """
                {"name":"Pkg Action",
                 "botKey":"cmmn-start-case-instance-bot",
                 "signalName":"pkgCase"}
                """);
        performOk(as(put("/api/forms/pkgForm"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"key":"pkgForm","name":"Pkg form",
                         "components":[{"id":"t","type":"text",
                                        "variable":"title",
                                        "label":"Title"}],
                         "outcomes":[{"value":"submit","primary":true}]}
                        """));
        saveCmmn("pkgCase", """
                {"securityPolicyKey":"pkgPolicy",
                 "sequenceKey":"pkgSeq",
                 "sequenceVariable":"pkgId"}
                """);
        for (String[] model : List.of(
                new String[]{"cmmn", "pkgCase"},
                new String[]{"form", "pkgForm"},
                new String[]{"action", "pkgAction"},
                new String[]{"query", "pkgQuery"},
                new String[]{"sequence", "pkgSeq"},
                new String[]{"security", "pkgPolicy"})) {
            assignModel(model[0], model[1], "pws", "papp");
        }
        JsonNode deployed = postJson(
                "/api/design/apps/papp/package/deploy", "olivia",
                DESIGNER, "{\"workspaceKey\":\"pws\"}");
        assertThat(deployed.path("status").asText())
                .isEqualTo("DEPLOYED");
        List<String> order = new ArrayList<>();
        deployed.path("models").forEach(
                entry -> order.add(entry.path("type").asText()));
        assertThat(order).containsExactly("security", "sequence",
                "query", "action", "form", "cmmn");
        assertThat(deployed.path("notes").toString())
                .contains("does not rewind");

        // Allocate, change the definition, roll back: definition is
        // restored, the counter is not rewound.
        JsonNode allocated = postJson(
                "/api/platform-api/sequence-models/pkgSeq/next",
                "olivia", READER, "{}");
        assertThat(allocated.path("formattedValue").asText())
                .isEqualTo("P-001");
        putJson("/api/platform-api/sequence-models/pkgSeq", DESIGNER,
                "{\"format\":{\"digits\":3,\"prefix\":\"Q-\"}}");
        // Deploy the change as package v2 first: rolling back to the
        // current deployed version is a no-op 409 (§7.2), so the
        // restore below must target v1 from a later deployed truth.
        JsonNode redeployed = postJson(
                "/api/design/apps/papp/package/deploy", "olivia",
                DESIGNER, "{\"workspaceKey\":\"pws\"}");
        assertThat(redeployed.path("status").asText())
                .isEqualTo("DEPLOYED");
        JsonNode rolledBack = postJson(
                "/api/design/apps/papp/package/rollback", "olivia",
                DESIGNER, "{\"workspaceKey\":\"pws\",\"version\":1}");
        assertThat(rolledBack.path("status").asText())
                .isEqualTo("DEPLOYED");
        JsonNode sequence = performOk(as(
                get("/api/platform-api/sequence-models/pkgSeq"),
                READER));
        assertThat(sequence.path("format").path("prefix").asText())
                .isEqualTo("P-");
        JsonNode next = postJson(
                "/api/platform-api/sequence-models/pkgSeq/next",
                "olivia", READER, "{}");
        assertThat(next.path("formattedValue").asText())
                .isEqualTo("P-002");
    }
}
