package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Backend batch: richText/signature/image/badge/progress/panel/tabs
 * components (definition + submission validation), Work inbox candidate
 * filter ({@code mine=true}) and claim, tenant-scoped identity directory,
 * and form file list/delete. File storage is redirected under target/.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-form-files-batch")
class FormBackendBatchTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String ACCESS_FORMS = "access-forms,access-modeling-write";
    private static final String APPROVER = "access-forms,approvers";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder, String user,
                                             String tenant) {
        return asGroups(builder, user, tenant, ACCESS_FORMS);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B asGroups(B builder, String user,
                                             String tenant, String groups) {
        return builder.header(USER, user).header(TENANT, tenant).header(GROUPS, groups);
    }

    // --- 1. New components -------------------------------------------------

    private static final String RICH_FORM = """
            {"key":"richForm","name":"Rich form","components":[
              {"id":"img","type":"image","src":"https://example.com/logo.png",
               "label":{"vi":"Logo","en":"Logo"}},
              {"id":"bdg","type":"badge","text":{"vi":"Mới","en":"New"},"level":"success"},
              {"id":"prg","type":"progress","variable":"completion","value":40},
              {"id":"pnl","type":"panel","label":{"vi":"Chi tiết","en":"Details"},"components":[
                {"id":"rt","type":"richText","variable":"description","required":true},
                {"id":"sig","type":"signature","variable":"signature"},
                {"id":"hid","type":"text","variable":"secretNote","required":true,
                 "visibleWhen":{"op":"eq","variable":"showSecret","value":true}}]},
              {"id":"show","type":"checkbox","variable":"showSecret"},
              {"id":"tbs","type":"tabs","tabs":[
                {"label":{"vi":"Một","en":"One"},"components":[
                  {"id":"t1","type":"text","variable":"tabNote","required":true}]},
                {"label":"Two","components":[
                  {"id":"t2","type":"text","variable":"tabExtra",
                   "requiredWhen":{"op":"eq","variable":"tabNote","value":"need-extra"}}]}]}],
             "outcomes":[{"value":"save","primary":true}]}
            """;

    @Test
    void newComponentsValidateAndSubmitFlat() throws Exception {
        mockMvc.perform(as(post("/api/forms/richForm/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(RICH_FORM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));
        mockMvc.perform(as(post("/api/forms"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(RICH_FORM))
                .andExpect(status().isOk());

        // Panel/tabs children bind flat; display + progress submit nothing;
        // the hidden panel child is neither required nor kept.
        String body = mockMvc.perform(as(post("/api/forms/richForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "description":"<p>hello</p>",
                                  "signature":"data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8Xw8AAwMCAO+ip1sAAAAASUVORK5CYII=",
                                  "secretNote":"junk","showSecret":false,
                                  "tabNote":"ok","completion":99,
                                  "img":"junk","bdg":"junk","prg":99}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.description").value("<p>hello</p>"))
                .andExpect(jsonPath("$.variables.signature")
                        .value("data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8Xw8AAwMCAO+ip1sAAAAASUVORK5CYII="))
                .andExpect(jsonPath("$.variables.tabNote").value("ok"))
                .andReturn().getResponse().getContentAsString();
        JsonNode variables = objectMapper.readTree(body).get("variables");
        for (String dropped : List.of("secretNote", "completion", "img", "bdg", "prg")) {
            assertThat(variables.has(dropped)).as(dropped).isFalse();
        }

        // visibleWhen inside a panel: showing the secret makes it required.
        mockMvc.perform(as(post("/api/forms/richForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "description":"<p>x</p>","showSecret":true,"tabNote":"ok"}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required'"
                        + " && @.variable=='secretNote')]").isNotEmpty());

        // requiredWhen inside tabs.
        mockMvc.perform(as(post("/api/forms/richForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "description":"<p>x</p>","tabNote":"need-extra"}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required'"
                        + " && @.variable=='tabExtra')]").isNotEmpty());

        // richText/signature must be strings.
        mockMvc.perform(as(post("/api/forms/richForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"save","variables":{
                                  "description":123,"signature":{"png":true},"tabNote":"ok"}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType'"
                        + " && @.variable=='description')]").isNotEmpty())
                .andExpect(jsonPath("$.problems[?(@.problemId=='invalidType'"
                        + " && @.variable=='signature')]").isNotEmpty());

        // Required richText inside the panel is enforced.
        mockMvc.perform(as(post("/api/forms/richForm/submit"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{\"tabNote\":\"ok\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='required'"
                        + " && @.variable=='description')]").isNotEmpty());
    }

    @Test
    void newComponentDefinitionProblems() throws Exception {
        assertInvalid("""
                {"key":"badImage","name":"x","components":[{"id":"i","type":"image"}]}
                """, "invalidComponent");
        assertInvalid("""
                {"key":"badBadge","name":"x","components":[{"id":"b","type":"badge","level":"info"}]}
                """, "invalidComponent");
        assertInvalid("""
                {"key":"badBadgeLevel","name":"x","components":[
                  {"id":"b","type":"badge","text":"hi","level":"critical"}]}
                """, "invalidComponent");
        assertInvalid("""
                {"key":"badProgress","name":"x","components":[
                  {"id":"p","type":"progress","value":150}]}
                """, "invalidComponent");
        assertInvalid("""
                {"key":"badPanel","name":"x","components":[{"id":"p","type":"panel","label":"P"}]}
                """, "invalidComponents");
        assertInvalid("""
                {"key":"badTabs","name":"x","components":[{"id":"t","type":"tabs","tabs":[]}]}
                """, "invalidComponent");
        assertInvalid("""
                {"key":"badTabChild","name":"x","components":[
                  {"id":"t","type":"tabs","tabs":[{"label":"One"}]}]}
                """, "invalidComponents");
        assertInvalid("""
                {"key":"badRich","name":"x","components":[{"id":"r","type":"richText"}]}
                """, "missingComponentVariable");
        // Duplicate variable across panel / tabs / subform boundaries.
        assertInvalid("""
                {"key":"dupAcross","name":"x","components":[
                  {"id":"p","type":"panel","components":[
                    {"id":"a","type":"text","variable":"note"}]},
                  {"id":"t","type":"tabs","tabs":[{"label":"One","components":[
                    {"id":"b","type":"text","variable":"note"}]}]}]}
                """, "duplicateVariable");
        assertInvalid("""
                {"key":"dupSubform","name":"x","components":[
                  {"id":"s","type":"subform","variable":"rows","repeat":true,"components":[
                    {"id":"a","type":"text","variable":"note"}]},
                  {"id":"p","type":"panel","components":[
                    {"id":"b","type":"text","variable":"note"}]}]}
                """, "duplicateVariable");
        // Progress referencing a bound variable is not a duplicate binding.
        mockMvc.perform(as(post("/api/forms/progressRef/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"progressRef","name":"x","components":[
                                  {"id":"n","type":"number","variable":"completion"},
                                  {"id":"p","type":"progress","variable":"completion"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));
    }

    private void assertInvalid(String definition, String problemId) throws Exception {
        String key = objectMapper.readTree(definition).get("key").asString();
        mockMvc.perform(as(post("/api/forms/" + key + "/validate"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON).content(definition))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"))
                .andExpect(jsonPath("$.validations[?(@.problemId=='" + problemId + "')]")
                        .isNotEmpty());
    }

    // --- 3. Work inbox mine + claim ----------------------------------------

    private Task startSampleReview() {
        String processInstanceId = runtimeService.startProcessInstanceByKey("loanApprovalSample",
                Map.of("applicant", "Olivia", "amount", 1000)).getId();
        return taskService.createTaskQuery().processInstanceId(processInstanceId).singleResult();
    }

    private Task rejectToRework() {
        Task review = startSampleReview();
        taskService.complete(review.getId(), Map.of("outcome", "reject"));
        return taskService.createTaskQuery()
                .processInstanceId(review.getProcessInstanceId()).singleResult();
    }

    private JsonNode workItems(String user, String groups, boolean mine) throws Exception {
        var request = get("/api/work/tasks");
        if (mine) {
            request = request.param("mine", "true");
        }
        String body = mockMvc.perform(asGroups(request, user, "default", groups))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("items");
    }

    private JsonNode findTask(JsonNode items, String taskId) {
        for (JsonNode item : items) {
            if (taskId.equals(item.path("taskId").asString())) {
                return item;
            }
        }
        return null;
    }

    @Test
    void mineFilterAndCandidateFieldsOnSampleTasks() throws Exception {
        Task review = startSampleReview();
        Task rework = rejectToRework();

        // Review stays assigned to olivia; rework is the claimable candidate task.
        assertThat(review.getAssignee()).isEqualTo("olivia");
        assertThat(rework.getName()).isEqualTo("Rework loan application");
        assertThat(rework.getAssignee()).isNull();

        // Candidate fields are people metadata: an outsider (olivia is
        // not in the approvers candidate group via her header groups)
        // sees them redacted, a candidate-group member sees them.
        JsonNode outsiderRow = findTask(workItems("olivia", ACCESS_FORMS, false),
                rework.getId());
        assertThat(outsiderRow.get("candidateGroups").size()).isZero();
        JsonNode all = workItems("reviewer", APPROVER, false);
        JsonNode reworkRow = findTask(all, rework.getId());
        assertThat(reworkRow).isNotNull();
        assertThat(reworkRow.get("assignee").isNull()).isTrue();
        assertThat(reworkRow.get("candidateGroups").get(0).asString()).isEqualTo("approvers");
        assertThat(reworkRow.get("candidateUsers").size()).isZero();
        // Reviewer is an outsider to olivia's assigned review task:
        // its (empty) candidate lists stay empty either way.
        JsonNode reviewRow = findTask(all, review.getId());
        assertThat(reviewRow.get("candidateUsers").size()).isZero();
        assertThat(reviewRow.get("candidateGroups").size()).isZero();

        // mine: assignee match for olivia, candidate-group match for a reviewer
        // in approvers, neither for a plain requester.
        assertThat(findTask(workItems("olivia", ACCESS_FORMS, true), review.getId())).isNotNull();
        assertThat(findTask(workItems("olivia", ACCESS_FORMS, true), rework.getId())).isNull();
        assertThat(findTask(workItems("reviewer", APPROVER, true), rework.getId())).isNotNull();
        assertThat(findTask(workItems("reviewer", APPROVER, true), review.getId())).isNull();
        assertThat(findTask(workItems("requester", "access-forms,users", true),
                rework.getId())).isNull();
        assertThat(findTask(workItems("requester", "access-forms,users", true),
                review.getId())).isNull();
    }

    @Test
    void claimCandidateRulesAndConflicts() throws Exception {
        Task rework = rejectToRework();

        // Not a candidate -> 403; other tenant -> 404; unknown -> 404.
        mockMvc.perform(asGroups(post("/api/work/tasks/" + rework.getId() + "/claim"),
                        "requester", "default", "access-forms,users"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId").value("taskNotCandidate"));
        // other-tenant-user is the seed directory member of tenant
        // "other" (reviewer presenting there is refused 403 by the
        // workspace-membership gate before tenant isolation applies).
        mockMvc.perform(asGroups(post("/api/work/tasks/" + rework.getId() + "/claim"),
                        "other-tenant-user", "other", APPROVER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("taskNotFound"));
        mockMvc.perform(asGroups(post("/api/work/tasks/no-such-task/claim"),
                        "reviewer", "default", APPROVER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("taskNotFound"));

        // Candidate-group member claims; response is the updated task row.
        mockMvc.perform(asGroups(post("/api/work/tasks/" + rework.getId() + "/claim"),
                        "reviewer", "default", APPROVER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskId").value(rework.getId()))
                .andExpect(jsonPath("$.assignee").value("reviewer"))
                .andExpect(jsonPath("$.candidateGroups[0]").value("approvers"));
        assertThat(taskService.createTaskQuery().taskId(rework.getId())
                .singleResult().getAssignee()).isEqualTo("reviewer");

        // Re-claim by the same user is idempotent; another candidate gets 409.
        mockMvc.perform(asGroups(post("/api/work/tasks/" + rework.getId() + "/claim"),
                        "reviewer", "default", APPROVER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").value("reviewer"));
        mockMvc.perform(asGroups(post("/api/work/tasks/" + rework.getId() + "/claim"),
                        "olivia", "default", APPROVER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.problemId").value("taskAlreadyClaimed"));

        // A task assigned from the start (review -> olivia) also conflicts.
        Task review = startSampleReview();
        mockMvc.perform(asGroups(post("/api/work/tasks/" + review.getId() + "/claim"),
                        "reviewer", "default", APPROVER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.problemId").value("taskAlreadyClaimed"));
    }

    @Test
    void claimCandidateUserAndNoCandidateTask() throws Exception {
        Task candidateUserTask = startClaimProcess("claimCandidateUserProcess",
                "flowable:candidateUsers=\"reviewer\"");
        assertThat(findTask(workItems("reviewer", ACCESS_FORMS, true),
                candidateUserTask.getId())).isNotNull();
        mockMvc.perform(as(post("/api/work/tasks/" + candidateUserTask.getId() + "/claim"),
                        "requester", "default"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId").value("taskNotCandidate"));
        mockMvc.perform(as(post("/api/work/tasks/" + candidateUserTask.getId() + "/claim"),
                        "reviewer", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").value("reviewer"))
                .andExpect(jsonPath("$.candidateUsers[0]").value("reviewer"));

        // No candidates at all: anyone in the tenant may claim.
        Task openTask = startClaimProcess("claimOpenProcess", "");
        mockMvc.perform(as(post("/api/work/tasks/" + openTask.getId() + "/claim"),
                        "requester", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").value("requester"));
    }

    private Task startClaimProcess(String key, String taskAttributes) {
        repositoryService.createDeployment().addString(key + ".bpmn20.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                    <userTask id="work" name="Claimable work" %s/>
                    <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(key, taskAttributes)).deploy();
        String processInstanceId = runtimeService.startProcessInstanceByKey(key).getId();
        return taskService.createTaskQuery().processInstanceId(processInstanceId).singleResult();
    }

    // --- 4. Identity per tenant ---------------------------------------------

    @Test
    void identityDirectoryIsTenantScoped() throws Exception {
        String defaultUsers = mockMvc.perform(as(get("/api/identity/users"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='olivia')].tenantId").value("default"))
                .andReturn().getResponse().getContentAsString();
        assertThat(defaultUsers).doesNotContain("other-tenant-user");

        mockMvc.perform(as(get("/api/identity/users"), "other-tenant-user", "other"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("other-tenant-user"))
                .andExpect(jsonPath("$.items[0].tenantId").value("other"));

        String defaultGroups = mockMvc.perform(as(get("/api/identity/groups"), "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='approvers')].label").value("Approvers"))
                .andReturn().getResponse().getContentAsString();
        assertThat(defaultGroups).doesNotContain("other-tenant-group");

        mockMvc.perform(as(get("/api/identity/groups"), "other-tenant-user", "other"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("other-tenant-group"));

        // A tenant with no directory entries sees an empty list, not the seed.
        mockMvc.perform(as(get("/api/identity/users"), "olivia", "acme"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mockMvc.perform(as(get("/api/identity/groups"), "olivia", "acme"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    // --- 5. File list/delete --------------------------------------------------

    private String upload(String user, String tenant, String name) throws Exception {
        String body = mockMvc.perform(as(multipart("/api/forms/files")
                                .file(new MockMultipartFile("file", name, "text/plain",
                                        ("content of " + name).getBytes(StandardCharsets.UTF_8))),
                        user, tenant))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("fileId").asString();
    }

    @Test
    void fileListAndDeleteAreTenantScoped() throws Exception {
        String first = upload("olivia", "default", "batch-first.txt");
        String second = upload("olivia", "default", "batch-second.txt");
        String otherTenantFile = upload("mallory", "other", "batch-other.txt");

        String listBody = mockMvc.perform(as(get("/api/forms/files"), "olivia", "default"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode items = objectMapper.readTree(listBody).get("items");
        List<String> listedIds = new ArrayList<>();
        List<String> createdAts = new ArrayList<>();
        for (JsonNode item : items) {
            listedIds.add(item.get("fileId").asString());
            createdAts.add(item.get("createdAt").asString());
            assertThat(item.get("tenantId").asString()).isEqualTo("default");
        }
        assertThat(listedIds).contains(first, second).doesNotContain(otherTenantFile);
        // Newest first.
        List<String> sortedDesc = new ArrayList<>(createdAts);
        sortedDesc.sort((a, b) -> b.compareTo(a));
        assertThat(createdAts).isEqualTo(sortedDesc);
        JsonNode secondRow = null;
        for (JsonNode item : items) {
            if (second.equals(item.get("fileId").asString())) {
                secondRow = item;
            }
        }
        assertThat(secondRow).isNotNull();
        assertThat(secondRow.get("name").asString()).isEqualTo("batch-second.txt");
        assertThat(secondRow.get("actor").asString()).isEqualTo("olivia");
        assertThat(secondRow.get("size").asLong()).isPositive();

        // Other tenant sees only its own file; deleting ours from there 404s
        // and leaves the file downloadable for its owner.
        String otherList = mockMvc.perform(as(get("/api/forms/files"), "mallory", "other"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(otherList).contains(otherTenantFile).doesNotContain(first);
        mockMvc.perform(as(delete("/api/forms/files/" + first), "mallory", "other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("fileNotFound"));
        mockMvc.perform(as(get("/api/forms/files/" + first), "olivia", "default"))
                .andExpect(status().isOk());

        // Owner delete: 204, then download/list/delete all show it gone.
        mockMvc.perform(as(delete("/api/forms/files/" + first), "olivia", "default"))
                .andExpect(status().isNoContent());
        mockMvc.perform(as(get("/api/forms/files/" + first), "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("fileNotFound"));
        mockMvc.perform(as(delete("/api/forms/files/" + first), "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("fileNotFound"));
        String afterDelete = mockMvc.perform(as(get("/api/forms/files"), "olivia", "default"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(afterDelete).doesNotContain(first).contains(second);

        mockMvc.perform(as(delete("/api/forms/files/no-such-file"), "olivia", "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("fileNotFound"));

        // Same permission as upload/download.
        mockMvc.perform(get("/api/forms/files")
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/forms/files/" + second)
                        .header(USER, "mallory").header(TENANT, "default").header(GROUPS, "users"))
                .andExpect(status().isForbidden());
    }
}
