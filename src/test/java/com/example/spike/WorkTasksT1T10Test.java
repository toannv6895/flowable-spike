package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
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
 * Tasks T1-T10 semantics (research 2026-12-18) + decisionService
 * seed evaluate bug (verify 2026-12-19: outputs was empty).
 */
@SpringBootTest
class WorkTasksT1T10Test {
    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private com.example.spike.org.infrastructure.persistence.UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "tasks-t1t10-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        seedUsers("olivia", "reviewer", "requester");
    }

    // Directory seed (wave1b runtime-1): assignee/watcher must be
    // known users of the tenant, fail-closed.
    private void seedUsers(String... userIds) {
        for (String userId : userIds) {
            if (users.findByTenantIdAndUserId(tenant, userId)
                    .isEmpty()) {
                var profile = new com.example.spike.org.infrastructure
                        .persistence.UserProfile();
                profile.setTenantId(tenant);
                profile.setUserId(userId);
                profile.setDisplayName(userId);
                profile.setActive(true);
                users.save(profile);
            }
        }
    }


    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder b, String user) {
        return b.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", "access-forms");
    }

    private JsonNode json(String body) throws Exception {
        return mapper.readTree(body);
    }

    private JsonNode postJson(String url, String user, String body)
            throws Exception {
        return json(mvc.perform(as(post(url), user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode getJson(String url, String user) throws Exception {
        return json(mvc.perform(as(get(url), user))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private List<String> ids(JsonNode list) {
        List<String> out = new ArrayList<>();
        list.path("items").forEach(i -> out.add(i.path("taskId").asText()));
        return out;
    }

    @Test
    void decisionServiceSeedEvaluateReturnsRealOutputs() throws Exception {
        // Verify input that returned outputs:{} on 2026-12-19.
        JsonNode evaluated = json(mvc.perform(post(
                        "/api/platform-api/decision-service-models/"
                                + "loanDecisionService/evaluate")
                        .header("X-User", "olivia")
                        .header("X-Tenant", "default")
                        .header("X-Groups", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"amount\":5000,"
                                + "\"riskTier\":\"LOW\"}}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(evaluated.path("outputs").path("approved").asBoolean())
                .isTrue();
        assertThat(evaluated.path("outputs").path("decision").asText())
                .isEqualTo("APPROVE");
        assertThat(evaluated.path("warnings").size()).isZero();

        // Explicit salary wins over the amount glue mapping.
        JsonNode manual = json(mvc.perform(post(
                        "/api/platform-api/decision-service-models/"
                                + "loanDecisionService/evaluate")
                        .header("X-User", "olivia")
                        .header("X-Tenant", "default")
                        .header("X-Groups", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"amount\":5000,"
                                + "\"salary\":100,\"riskTier\":\"LOW\"}}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(manual.path("outputs").path("decision").asText())
                .isEqualTo("MANUAL_REVIEW");
    }

    @Test
    void inboxFiltersSortPaginationAndAdHocLifecycle() throws Exception {
        // T8: name required, owner = creator, no form/scope.
        mvc.perform(as(post("/api/work/tasks"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"no name\"}"))
                .andExpect(status().isBadRequest());
        JsonNode adhoc = postJson("/api/work/tasks", "olivia",
                "{\"name\":\"Adhoc review\",\"description\":\"check\","
                        + "\"dueDate\":\"2026-12-25T00:00:00Z\","
                        + "\"priority\":70}");
        String taskId = adhoc.path("taskId").asText();
        assertThat(adhoc.path("owner").asText()).isEqualTo("olivia");
        assertThat(adhoc.path("assignee").isNull()).isTrue();
        assertThat(adhoc.path("formKey").isNull()).isTrue();
        assertThat(adhoc.path("state").asText()).isEqualTo("open");

        JsonNode later = postJson("/api/work/tasks", "olivia",
                "{\"name\":\"Later task\",\"assignee\":\"olivia\","
                        + "\"dueDate\":\"2026-12-28T00:00:00Z\","
                        + "\"priority\":10}");
        JsonNode sooner = postJson("/api/work/tasks", "olivia",
                "{\"name\":\"Sooner task\",\"assignee\":\"olivia\","
                        + "\"dueDate\":\"2026-12-21T00:00:00Z\","
                        + "\"priority\":10}");

        // T1 filters + counts, no Created by me.
        JsonNode unassigned = getJson(
                "/api/work/tasks?filter=unassigned", "olivia");
        assertThat(ids(unassigned)).contains(taskId)
                .doesNotContain(later.path("taskId").asText());
        assertThat(unassigned.path("counts").has("createdByMe")).isFalse();
        assertThat(unassigned.path("counts").path("completed").asInt())
                .isZero();
        JsonNode mine = getJson("/api/work/tasks?filter=mine", "olivia");
        assertThat(ids(mine)).contains(later.path("taskId").asText(),
                sooner.path("taskId").asText());
        // Default sort: due asc.
        List<String> mineIds = ids(mine);
        assertThat(mineIds.indexOf(sooner.path("taskId").asText()))
                .isLessThan(mineIds.indexOf(later.path("taskId").asText()));
        // Pagination start/size/total.
        JsonNode page = getJson(
                "/api/work/tasks?filter=open&start=0&size=2", "olivia");
        assertThat(page.path("items").size()).isEqualTo(2);
        assertThat(page.path("total").asInt()).isGreaterThanOrEqualTo(3);
        assertThat(page.path("size").asInt()).isEqualTo(2);
        // Search q.
        JsonNode found = getJson(
                "/api/work/tasks?filter=all&q=adhoc", "olivia");
        assertThat(ids(found)).containsExactly(taskId);

        // T2/T3: unassigned cannot complete; claim first.
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/actions"),
                        "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"complete\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.problemId").value("taskNotClaimed"));
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/claim"),
                        "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").value("olivia"));

        // T3 save keeps real form values as draft, no completion.
        JsonNode saved = postJson("/api/work/tasks/" + taskId + "/actions",
                "olivia",
                "{\"action\":\"save\",\"variables\":"
                        + "{\"applicant\":\"Dung\",\"amount\":12345}}");
        assertThat(saved.path("saved").asBoolean()).isTrue();
        assertThat(taskService.getVariablesLocal(taskId))
                .containsEntry("applicant", "Dung")
                .containsEntry("amount", 12345)
                .doesNotContainKey("draftSavedAt");
        assertThat(ids(getJson("/api/work/tasks?filter=open", "olivia")))
                .contains(taskId);

        // T10 rename.
        postJson("/api/work/tasks/" + taskId + "/actions", "olivia",
                "{\"action\":\"rename\",\"name\":\"Adhoc renamed\"}");
        assertThat(getJson("/api/work/tasks/" + taskId, "olivia")
                .path("task").path("name").asText())
                .isEqualTo("Adhoc renamed");

        // T4 people participant + T5 comment edit/delete own only.
        JsonNode people = postJson(
                "/api/work/tasks/" + taskId + "/watchers", "olivia",
                "{\"userId\":\"reviewer\",\"type\":\"participant\"}");
        assertThat(people.path("people").path("participants").toString())
                .contains("reviewer");
        JsonNode comment = postJson(
                "/api/work/tasks/" + taskId + "/comments", "olivia",
                "{\"message\":\"first\"}");
        String commentId = comment.path("id").asText();
        assertThat(comment.path("userId").asText()).isEqualTo("olivia");
        mvc.perform(as(put("/api/work/tasks/" + taskId + "/comments/"
                                + commentId), "reviewer")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hijack\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(put("/api/work/tasks/" + taskId + "/comments/"
                                + commentId), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"edited\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("edited"));

        mvc.perform(as(delete("/api/work/tasks/" + taskId + "/comments/"
                        + commentId), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));

        // T5 subtask assignee/due/description; cascade on complete.
        JsonNode sub = postJson("/api/work/tasks/" + taskId + "/subtasks",
                "olivia",
                "{\"name\":\"Sub check\",\"assignee\":\"reviewer\","
                        + "\"dueDate\":\"2026-12-24T00:00:00Z\","
                        + "\"description\":\"sub desc\"}");
        String subId = sub.path("taskId").asText();
        assertThat(sub.path("assignee").asText()).isEqualTo("reviewer");
        assertThat(sub.path("description").asText()).isEqualTo("sub desc");
        assertThat(sub.path("parentTaskId").asText()).isEqualTo(taskId);

        JsonNode completed = postJson(
                "/api/work/tasks/" + taskId + "/actions", "olivia",
                "{\"action\":\"complete\"}");
        assertThat(completed.path("completed").asBoolean()).isTrue();
        // Subtask closed by cascade, parent in Completed/All not Open.
        assertThat(ids(getJson("/api/work/tasks?filter=open", "olivia")))
                .doesNotContain(taskId, subId);
        JsonNode completedList = getJson(
                "/api/work/tasks?filter=completed", "olivia");
        assertThat(ids(completedList)).contains(taskId, subId);
        assertThat(ids(getJson("/api/work/tasks?filter=all", "olivia")))
                .contains(taskId);

        // T7 typed history + completed detail read-only, no audit.
        JsonNode detail = getJson("/api/work/tasks/" + taskId, "olivia");
        assertThat(detail.path("task").path("state").asText())
                .isEqualTo("completed");
        assertThat(detail.has("audit")).isFalse();
        List<String> types = new ArrayList<>();
        detail.path("history").forEach(h -> types.add(h.path("type").asText()));
        assertThat(types).contains("USER_TASK_CREATED",
                "USER_TASK_COMPLETED");
        assertThat(detail.path("permissions").size()).isZero();

        // Tenant isolation + permission.
        mvc.perform(get("/api/work/tasks/" + taskId)
                        .header("X-User", "olivia")
                        .header("X-Tenant", "other-tenant")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/work/tasks?filter=open")
                        .header("X-User", "requester")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "users"))
                .andExpect(status().isForbidden());
    }

    @Test
    void completeReturnsNextInvolvedTaskInSameScope() throws Exception {
        String key = "parallelTasks" + System.nanoTime();
        repositoryService.createDeployment()
                .addString(key + ".bpmn20.xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                            xmlns:flowable="http://flowable.org/bpmn"
                            targetNamespace="http://example">
                          <process id="%s" isExecutable="true">
                            <startEvent id="start"/>
                            <parallelGateway id="fork"/>
                            <userTask id="taskA" name="Task A"
                                flowable:assignee="olivia"/>
                            <userTask id="taskB" name="Task B"
                                flowable:assignee="olivia"/>
                            <parallelGateway id="join"/>
                            <endEvent id="end"/>
                            <sequenceFlow id="f1" sourceRef="start" targetRef="fork"/>
                            <sequenceFlow id="f2" sourceRef="fork" targetRef="taskA"/>
                            <sequenceFlow id="f3" sourceRef="fork" targetRef="taskB"/>
                            <sequenceFlow id="f4" sourceRef="taskA" targetRef="join"/>
                            <sequenceFlow id="f5" sourceRef="taskB" targetRef="join"/>
                            <sequenceFlow id="f6" sourceRef="join" targetRef="end"/>
                          </process>
                        </definitions>
                        """.formatted(key))
                .tenantId(tenant)
                .deploy();
        var instance = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(key).tenantId(tenant).start();
        var tasks = taskService.createTaskQuery()
                .processInstanceId(instance.getId()).list();
        assertThat(tasks).hasSize(2);
        String first = tasks.get(0).getId();
        String other = tasks.get(1).getId();
        JsonNode result = postJson(
                "/api/work/tasks/" + first + "/actions", "olivia",
                "{\"action\":\"complete\"}");
        assertThat(result.path("nextTaskId").asText()).isEqualTo(other);
        assertThat(result.path("nextTask").path("name").asText())
                .isIn("Task A", "Task B");
    }
}
