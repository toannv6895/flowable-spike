package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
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
 * Wave-1 test-army regressions for Work/Tasks: object-level
 * authorization without a security policy, input validation,
 * no-identity rejection, instance pagination/search.
 */
@SpringBootTest
class WorkTasksWave1RegressionTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    @Autowired private com.example.spike.identity.sync.CanonicalGroupRepository canonicalGroups;
    @Autowired private com.example.spike.identity.sync.GroupMemberRepository groupMembers;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "work-wave1-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String userId : new String[] {"alice", "bob", "mallory", "manager"}) {
            UserProfile profile = new UserProfile();
            profile.setTenantId(tenant);
            profile.setUserId(userId);
            profile.setDisplayName(userId);
            profile.setActive(true);
            users.save(profile);
        }
        // Directory admin (wave1b adv-1): header "admin" alone
        // grants nothing; manager's admin comes from membership.
        var admin = new com.example.spike.identity.sync.CanonicalGroup();
        admin.setTenantId(tenant);
        admin.setKind(com.example.spike.identity.sync.CanonicalGroup.KIND_GROUP);
        admin.setGroupKey("admin");
        admin.setDisplayName("Admin");
        admin.setActive(true);
        canonicalGroups.save(admin);
        var member = new com.example.spike.identity.sync.GroupMember();
        member.setTenantId(tenant);
        member.setKind(com.example.spike.identity.sync.CanonicalGroup.KIND_GROUP);
        member.setGroupKey("admin");
        member.setUserId("manager");
        member.setSource("test");
        groupMembers.save(member);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder b, String user) {
        return as(b, user, "access-forms");
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder b, String user,
            String groups) {
        return b.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", groups);
    }

    private JsonNode postJson(String url, String user, String body)
            throws Exception {
        return mapper.readTree(mvc.perform(as(post(url), user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private void actionStatus(String taskId, String user, String groups,
                              String body, int expected) throws Exception {
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/actions"),
                        user, groups)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().is(expected));
    }

    private JsonNode getJson(String url, String user) throws Exception {
        return mapper.readTree(mvc.perform(as(get(url), user))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private boolean containsTask(JsonNode page, String taskId) {
        for (JsonNode item : page.path("items")) {
            if (taskId.equals(item.path("taskId").asText())) {
                return true;
            }
        }
        return false;
    }

    @Test
    void nonAssigneeCannotWriteTaskAndAdminCan() throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev alice task\","
                        + "\"assignee\":\"alice\"}");
        String taskId = task.path("taskId").asText();

        // Mallory: every write is 403, including self-adding as
        // candidate/participant through the watchers endpoint.
        for (String body : new String[] {
                "{\"action\":\"complete\"}",
                "{\"action\":\"rename\",\"name\":\"hijacked\"}",
                "{\"action\":\"reassign\",\"assignee\":\"mallory\"}",
                "{\"action\":\"delegate\",\"assignee\":\"mallory\"}",
                "{\"action\":\"unclaim\"}",
                "{\"action\":\"save\",\"variables\":{}}",
                "{\"action\":\"priority\",\"priority\":10}",
                "{\"action\":\"abandon\",\"reason\":\"x\"}"}) {
            actionStatus(taskId, "mallory", "access-forms", body, 403);
        }
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/watchers"),
                        "mallory")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"mallory\","
                                + "\"type\":\"candidate\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/comments"),
                        "mallory")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hi\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/comments"),
                        "mallory"))
                .andExpect(status().isForbidden());

        // Detail for an outsider advertises no write permissions.
        JsonNode detail = mapper.readTree(mvc.perform(
                        as(get("/api/work/tasks/" + taskId), "mallory"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(detail.path("permissions").toString())
                .doesNotContain("task.complete", "task.delete",
                        "task.change-assignee");
        assertThat(detail.path("comments").size()).isZero();

        // Admin/manager may reassign; only the new assignee (or an
        // admin) completes — the owner who assigned it away cannot
        // (wave1 adv-1).
        actionStatus(taskId, "manager", "access-forms,admin",
                "{\"action\":\"reassign\",\"assignee\":\"bob\"}", 200);
        actionStatus(taskId, "alice", "access-forms",
                "{\"action\":\"complete\"}", 403);
        actionStatus(taskId, "bob", "access-forms",
                "{\"action\":\"complete\"}", 200);
        // A fresh task owned+assigned to bob is closed to alice.
        JsonNode bobTask = postJson("/api/work/tasks", "bob",
                "{\"name\":\"army-work-tasks-dev bob task\","
                        + "\"assignee\":\"bob\"}");
        actionStatus(bobTask.path("taskId").asText(), "alice",
                "access-forms", "{\"action\":\"complete\"}", 403);
        actionStatus(bobTask.path("taskId").asText(), "bob",
                "access-forms", "{\"action\":\"complete\"}", 200);
    }

    @Test
    void invalidInputIsClean400() throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev validate\","
                        + "\"assignee\":\"alice\"}");
        String taskId = task.path("taskId").asText();
        for (String body : new String[] {
                "{\"action\":\"priority\",\"priority\":\"not-a-number\"}",
                "{\"action\":\"priority\",\"priority\":9999}",
                "{\"action\":\"priority\",\"priority\":-5}",
                "{\"action\":\"dueDate\",\"dueDate\":\"not-a-date\"}",
                "{\"action\":\"reassign\",\"assignee\":\"ghost-user\"}",
                "{\"action\":\"rename\",\"name\":\""
                        + "x".repeat(300) + "\"}"}) {
            mvc.perform(as(post("/api/work/tasks/" + taskId + "/actions"),
                            "alice")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").isString());
        }
        mvc.perform(as(post("/api/work/tasks"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + "y".repeat(300)
                                + "\"}"))
                .andExpect(status().isBadRequest());
        // Valid values still work.
        actionStatus(taskId, "alice", "access-forms",
                "{\"action\":\"priority\",\"priority\":90}", 200);
        actionStatus(taskId, "alice", "access-forms",
                "{\"action\":\"dueDate\","
                        + "\"dueDate\":\"2026-12-25T00:00:00Z\"}", 200);
    }

    @Test
    void noIdentityIs401NotSystem() throws Exception {
        mvc.perform(get("/api/work/tasks?filter=open"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/work/case-instances"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/work/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void instanceListsPaginateAndSearch() throws Exception {
        for (int i = 0; i < 3; i++) {
            postJson("/api/work/sample-case/start", "alice", "{}");
        }
        JsonNode page = mapper.readTree(mvc.perform(as(get(
                        "/api/work/case-instances?start=0&size=2"),
                        "alice"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(page.path("total").asInt()).isGreaterThanOrEqualTo(3);
        assertThat(page.path("items").size()).isEqualTo(2);
        assertThat(page.path("size").asInt()).isEqualTo(2);

        JsonNode none = mapper.readTree(mvc.perform(as(get(
                        "/api/work/case-instances?q=no-such-case-zzz"),
                        "alice"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(none.path("total").asInt()).isZero();
        assertThat(none.path("items").size()).isZero();

        JsonNode processes = mapper.readTree(mvc.perform(as(get(
                        "/api/work/process-instances?start=0&size=5"),
                        "alice"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(processes.has("total")).isTrue();
        assertThat(processes.has("start")).isTrue();
        assertThat(processes.has("size")).isTrue();
    }

    @Test
    void nonAssigneeCannotSubmitTaskForm() throws Exception {
        postJson("/api/work/sample-process/deploy", "alice", "{}");
        JsonNode started = postJson(
                "/api/work/definitions/process/loanApprovalSample/start",
                "alice",
                "{\"variables\":{\"applicant\":\"Alice\","
                        + "\"amount\":1000,\"loanType\":\"personal\","
                        + "\"confirmed\":true}}");
        String processId = started.path("processInstanceId").asText();
        if (processId.isBlank()) {
            processId = started.path("instanceId").asText();
        }
        JsonNode tasks = mapper.readTree(mvc.perform(as(get(
                        "/api/work/tasks?filter=open&size=50"), "alice"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String taskId = null;
        for (JsonNode item : tasks.path("items")) {
            if (processId.equals(
                    item.path("processInstanceId").asText())) {
                taskId = item.path("taskId").asText();
            }
        }
        assertThat(taskId).isNotBlank();
        String submit = "{\"outcome\":\"approve\",\"variables\":"
                + "{\"applicant\":\"Alice\",\"amount\":1000,"
                + "\"loanType\":\"personal\",\"confirmed\":true}}";
        mvc.perform(as(post("/api/forms/tasks/" + taskId + "/submit"),
                        "mallory")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submit))
                .andExpect(status().isForbidden());
        // Assignee of the sample task is olivia in the seed model;
        // admin completes on her behalf.
        mvc.perform(as(post("/api/forms/tasks/" + taskId + "/submit"),
                        "manager", "access-forms,admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submit))
                .andExpect(status().isOk());
    }

    @Test
    void outsiderPermissionsMatchEnforcement() throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev2 perms\","
                        + "\"assignee\":\"alice\"}");
        String taskId = task.path("taskId").asText();

        // Outsider: detail must not advertise comment/document/
        // identity-link reads that the endpoints deny with 403.
        JsonNode detail = mapper.readTree(mvc.perform(
                        as(get("/api/work/tasks/" + taskId), "mallory"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(detail.path("permissions").toString())
                .doesNotContain("task.comment.view",
                        "task.document.view", "task.identitylink.view");
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/comments"),
                        "mallory"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents"),
                        "mallory"))
                .andExpect(status().isForbidden());

        // Participant: advertised reads actually work.
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/watchers"),
                        "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"bob\","
                                + "\"type\":\"participant\"}"))
                .andExpect(status().isOk());
        JsonNode bobDetail = mapper.readTree(mvc.perform(
                        as(get("/api/work/tasks/" + taskId), "bob"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(bobDetail.path("permissions").toString())
                .contains("task.comment.view", "task.document.view");
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/comments"),
                        "bob"))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents"),
                        "bob"))
                .andExpect(status().isOk());
    }

    @Test
    void completeWithoutOutcomeIsClean422() throws Exception {
        postJson("/api/work/sample-process/deploy", "alice", "{}");
        JsonNode started = postJson(
                "/api/work/definitions/process/loanApprovalSample/start",
                "alice",
                "{\"variables\":{\"applicant\":\"Alice\","
                        + "\"amount\":1000,\"loanType\":\"personal\","
                        + "\"confirmed\":true}}");
        String processId = started.path("processInstanceId").asText();
        if (processId.isBlank()) {
            processId = started.path("instanceId").asText();
        }
        JsonNode tasks = mapper.readTree(mvc.perform(as(get(
                        "/api/work/tasks?filter=open&size=50"), "alice"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String taskId = null;
        String assignee = null;
        for (JsonNode item : tasks.path("items")) {
            if (processId.equals(
                    item.path("processInstanceId").asText())) {
                taskId = item.path("taskId").asText();
                assignee = item.path("assignee").asText();
            }
        }
        assertThat(taskId).isNotBlank();
        // Alice is an outsider on olivia's review task: the list row
        // redacts the assignee (wave1 regression-adversarial-1), so
        // act as the sample's known assignee below.
        assertThat(assignee).isBlank();
        assignee = "olivia";
        // Assignee completes without the outcome the form needs:
        // clean 422 naming the missing value (form validation on
        // the /actions path, wave1b fresh runtime-1), no raw
        // Spring payload.
        String body = mvc.perform(as(post(
                        "/api/work/tasks/" + taskId + "/actions"),
                        assignee == null || assignee.isBlank()
                                ? "alice" : assignee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"complete\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("outcome")
                .doesNotContain("\"path\"", "\"timestamp\"",
                        "PropertyNotFound");
        // Task is still open and completable with the outcome.
        actionStatus(taskId,
                assignee == null || assignee.isBlank()
                        ? "alice" : assignee,
                "access-forms",
                "{\"action\":\"complete\",\"outcome\":\"approve\"}",
                200);
    }

    @Test
    void delegateCompleteResolvesBackToOwnerNotCompleted()
            throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev delegate\","
                        + "\"assignee\":\"alice\"}");
        String taskId = task.path("taskId").asText();
        actionStatus(taskId, "alice", "access-forms",
                "{\"action\":\"delegate\",\"assignee\":\"bob\"}", 200);
        JsonNode result = postJson(
                "/api/work/tasks/" + taskId + "/actions", "bob",
                "{\"action\":\"complete\"}");
        assertThat(result.path("completed").asBoolean()).isFalse();
        assertThat(result.path("resolved").asBoolean()).isTrue();
        assertThat(result.path("assignee").asText()).isEqualTo("alice");
        JsonNode open = getJson(
                "/api/work/tasks?filter=open&q=delegate", "alice");
        assertThat(containsTask(open, taskId)).isTrue();
        JsonNode completed = getJson(
                "/api/work/tasks?filter=completed&q=delegate", "alice");
        assertThat(containsTask(completed, taskId)).isFalse();
    }

    @Test
    void forMeExcludesCandidateTaskClaimedByColleague()
            throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev pool\"}");
        String taskId = task.path("taskId").asText();
        for (String candidate : new String[] {"alice", "bob", "mallory", "manager"}) {
            mvc.perform(as(post("/api/work/tasks/" + taskId + "/watchers"),
                            "alice")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"userId\":\"" + candidate
                                    + "\",\"type\":\"candidate\"}"))
                    .andExpect(status().isOk());
        }
        // Unassigned pool: bob (candidate) sees it in For me.
        assertThat(containsTask(getJson(
                "/api/work/tasks?filter=mine&q=pool", "bob"), taskId))
                .isTrue();
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/claim"),
                        "alice"))
                .andExpect(status().isOk());
        // Claimed by alice: no longer in bob's For me or its count.
        JsonNode bobMine = getJson(
                "/api/work/tasks?filter=mine&q=pool", "bob");
        assertThat(containsTask(bobMine, taskId)).isFalse();
        assertThat(bobMine.path("counts").path("mine").asInt()).isZero();
        assertThat(containsTask(getJson(
                "/api/work/tasks?filter=mine&q=pool", "alice"), taskId))
                .isTrue();
    }

    @Test
    void completedDetailKeepsInvolvementGate() throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev historic\","
                        + "\"assignee\":\"alice\"}");
        String taskId = task.path("taskId").asText();
        postJson("/api/work/tasks/" + taskId + "/comments", "alice",
                "{\"message\":\"secret note\"}");
        postJson("/api/work/tasks/" + taskId + "/documents", "alice",
                "{\"name\":\"note.txt\",\"url\":\"https://example.invalid/n\"}");
        actionStatus(taskId, "alice", "access-forms",
                "{\"action\":\"complete\"}", 200);
        JsonNode outsider = getJson("/api/work/tasks/" + taskId, "mallory");
        assertThat(outsider.path("comments").size()).isZero();
        assertThat(outsider.path("documents").size()).isZero();
        JsonNode owner = getJson("/api/work/tasks/" + taskId, "alice");
        assertThat(owner.path("comments").size()).isEqualTo(1);
        assertThat(owner.path("documents").size()).isEqualTo(1);
    }

    @Test
    void searchMatchesAssigneeAndCountsFollowSearch()
            throws Exception {
        postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev alpha\","
                        + "\"assignee\":\"alice\"}");
        postJson("/api/work/tasks", "bob",
                "{\"name\":\"army-work-tasks-dev beta\","
                        + "\"assignee\":\"bob\"}");
        JsonNode byAssignee = getJson(
                "/api/work/tasks?filter=open&q=alice", "alice");
        assertThat(byAssignee.path("total").asInt()).isEqualTo(1);
        assertThat(byAssignee.path("counts").path("open").asInt())
                .isEqualTo(1);
        assertThat(byAssignee.path("counts").path("mine").asInt())
                .isEqualTo(1);
    }

    @Test
    void taskSortAndSlaFilterAreGlobalBeforePaging() throws Exception {
        for (String name : new String[] {"ccc", "aaa", "bbb"}) {
            postJson("/api/work/tasks", "alice",
                    "{\"name\":\"army-work-tasks-dev sort-" + name
                            + "\",\"assignee\":\"alice\"}");
        }
        JsonNode first = getJson("/api/work/tasks?filter=open"
                + "&q=sort-&sort=name&size=1", "alice");
        assertThat(first.path("total").asInt()).isEqualTo(3);
        assertThat(first.path("items").get(0).path("name").asText())
                .endsWith("sort-aaa");
        JsonNode noSla = getJson("/api/work/tasks?filter=open"
                + "&q=sort-&sla=none&size=10", "alice");
        assertThat(noSla.path("total").asInt()).isEqualTo(3);
        JsonNode breached = getJson("/api/work/tasks?filter=open"
                + "&q=sort-&sla=breached&size=10", "alice");
        assertThat(breached.path("total").asInt()).isZero();
    }

    @Test
    void unifiedInstancesTotalFilterAndAuditTrail() throws Exception {
        JsonNode started = postJson("/api/work/sample-case/start",
                "alice", "{}");
        String caseId = started.path("caseInstanceId").asText();
        if (caseId.isBlank()) {
            caseId = started.path("instanceId").asText();
        }
        assertThat(caseId).isNotBlank();
        JsonNode page = getJson(
                "/api/work/instances?start=0&size=1&sort=oldest", "alice");
        assertThat(page.path("total").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(page.path("items").size()).isEqualTo(1);
        assertThat(page.path("items").get(0).has("kind")).isTrue();
        JsonNode mine = getJson(
                "/api/work/instances?filter=mine&size=50", "alice");
        boolean found = false;
        for (JsonNode item : mine.path("items")) {
            if (caseId.equals(item.path("id").asText())) {
                found = true;
            }
        }
        assertThat(found).isTrue();
        // Create -> audit exists on the case scope.
        JsonNode trail = getJson("/api/work/audit-trail?scopeType=cmmn"
                + "&scopeId=" + caseId, "alice");
        assertThat(trail.path("total").asInt()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void ownerCannotCompleteOthersTaskWatcherDedupeCommentCap()
            throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev owner-complete\","
                        + "\"assignee\":\"bob\"}");
        String taskId = task.path("taskId").asText();
        // Owner alice assigned it to bob: complete is 403 and the
        // detail does not advertise task.complete to her.
        actionStatus(taskId, "alice", "access-forms",
                "{\"action\":\"complete\"}", 403);
        JsonNode aliceDetail = getJson("/api/work/tasks/" + taskId,
                "alice");
        assertThat(aliceDetail.path("permissions").toString())
                .doesNotContain("task.complete");
        // Save with nothing entered is honest: saved=false.
        JsonNode saved = postJson("/api/work/tasks/" + taskId
                + "/actions", "bob",
                "{\"action\":\"save\",\"variables\":{}}");
        assertThat(saved.path("saved").asBoolean()).isFalse();
        assertThat(saved.path("savedVariables").size()).isZero();
        // Watcher add is idempotent.
        for (int i = 0; i < 2; i++) {
            mvc.perform(as(post("/api/work/tasks/" + taskId
                            + "/watchers"), "bob")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"userId\":\"alice\"}"))
                    .andExpect(status().isOk());
        }
        JsonNode detail = getJson("/api/work/tasks/" + taskId, "bob");
        int aliceWatchers = 0;
        for (JsonNode watcher : detail.path("people")
                .path("watchers")) {
            if ("alice".equals(watcher.asText())) aliceWatchers++;
        }
        assertThat(aliceWatchers).isEqualTo(1);
        // Comment cap: 10000 chars is a clean 400, normal is fine.
        mvc.perform(as(post("/api/work/tasks/" + taskId
                        + "/comments"), "bob")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\""
                                + "x".repeat(10000) + "\"}"))
                .andExpect(status().isBadRequest());
        postJson("/api/work/tasks/" + taskId + "/comments", "bob",
                "{\"message\":\"ok\"}");
        // Assignee completes; admin completes another's task.
        actionStatus(taskId, "bob", "access-forms",
                "{\"action\":\"complete\"}", 200);
        JsonNode second = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev admin-complete\","
                        + "\"assignee\":\"bob\"}");
        actionStatus(second.path("taskId").asText(), "manager",
                "access-forms,admin", "{\"action\":\"complete\"}",
                200);
    }

    @Test
    void listValidationIsConsistentAndInstanceCountsSplit()
            throws Exception {
        for (String url : new String[] {
                "/api/work/instances?filter=bogus",
                "/api/work/instances?filter=OPEN",
                "/api/work/instances?sort=bogus",
                "/api/work/instances?sla=bogus",
                "/api/work/tasks?filter=OPEN",
                "/api/work/tasks?sort=bogus",
                "/api/work/tasks?sla=bogus",
                "/api/work/case-instances?filter=OPEN",
                "/api/work/case-instances?filter=bogus"}) {
            mvc.perform(as(get(url), "alice"))
                    .andExpect(status().isBadRequest());
        }
        // Canonical aliases agree across endpoints (adv-5).
        for (String url : new String[] {
                "/api/work/case-instances?filter=forMe",
                "/api/work/case-instances?filter=forme",
                "/api/work/case-instances?filter=mine",
                "/api/work/instances?filter=forMe",
                "/api/work/tasks?filter=forMe"}) {
            mvc.perform(as(get(url), "alice"))
                    .andExpect(status().isOk());
        }
        postJson("/api/work/sample-case/start", "alice", "{}");
        JsonNode page = getJson("/api/work/instances?size=1", "alice");
        int caseCount = page.path("counts").path("case").asInt();
        int processCount = page.path("counts").path("process")
                .asInt();
        assertThat(caseCount).isGreaterThanOrEqualTo(1);
        assertThat(caseCount + processCount)
                .isEqualTo(page.path("total").asInt());
        // Engine-paged tasks: page + counts stay consistent.
        for (int i = 0; i < 3; i++) {
            postJson("/api/work/tasks", "alice",
                    "{\"name\":\"army-work-tasks-dev paged-" + i
                            + "\",\"assignee\":\"alice\"}");
        }
        JsonNode tasks = getJson(
                "/api/work/tasks?filter=mine&size=2", "alice");
        assertThat(tasks.path("items").size()).isEqualTo(2);
        assertThat(tasks.path("total").asInt())
                .isGreaterThanOrEqualTo(3);
        assertThat(tasks.path("counts").path("mine").asInt())
                .isEqualTo(tasks.path("total").asInt());
        JsonNode unassigned = getJson(
                "/api/work/tasks?filter=unassigned&size=2", "alice");
        assertThat(unassigned.path("counts").path("unassigned")
                .asInt()).isEqualTo(unassigned.path("total").asInt());
    }

    @Test
    void enginePagedSearchAssigneeAndInstanceSearch()
            throws Exception {
        // Round2 adv-2/GEN-3: search + assignee narrowing run in
        // engine queries; rows, total and chip counts must agree.
        for (int i = 0; i < 3; i++) {
            postJson("/api/work/tasks", "alice",
                    "{\"name\":\"army-work-tasks-dev2 needle-" + i
                            + "\",\"assignee\":\"alice\"}");
        }
        postJson("/api/work/tasks", "bob",
                "{\"name\":\"army-work-tasks-dev2 needle-bob\","
                        + "\"assignee\":\"bob\"}");
        JsonNode searched = getJson("/api/work/tasks?filter=open"
                + "&q=NEEDLE-&size=2", "alice");
        assertThat(searched.path("total").asInt()).isEqualTo(4);
        assertThat(searched.path("items").size()).isEqualTo(2);
        assertThat(searched.path("counts").path("open").asInt())
                .isEqualTo(4);
        assertThat(searched.path("counts").path("mine").asInt())
                .isEqualTo(3);
        JsonNode byAssignee = getJson("/api/work/tasks?filter=open"
                + "&q=needle-&assignee=bob&size=10", "alice");
        assertThat(byAssignee.path("total").asInt()).isEqualTo(1);
        assertThat(byAssignee.path("counts").path("mine").asInt())
                .isZero();
        JsonNode wildcard = getJson("/api/work/tasks?filter=open"
                + "&q=%25&size=10", "alice");
        assertThat(wildcard.path("total").asInt()).isZero();

        postJson("/api/work/sample-case/start", "alice", "{}");
        postJson("/api/work/sample-case/start", "alice", "{}");
        JsonNode instances = getJson(
                "/api/work/instances?q=alice&size=10", "alice");
        assertThat(instances.path("total").asInt())
                .isGreaterThanOrEqualTo(1);
        JsonNode noInstances = getJson(
                "/api/work/instances?q=no-such-instance-zzz&size=10",
                "alice");
        assertThat(noInstances.path("total").asInt()).isZero();
        JsonNode completedCases = getJson(
                "/api/work/case-instances?filter=completed&size=2",
                "alice");
        assertThat(completedCases.path("items").size())
                .isLessThanOrEqualTo(2);
        JsonNode allCases = getJson(
                "/api/work/case-instances?filter=all&size=2", "alice");
        assertThat(allCases.path("items").size()).isEqualTo(2);
        assertThat(allCases.path("total").asInt())
                .isGreaterThanOrEqualTo(2);
    }
}
