package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import com.example.spike.org.infrastructure.persistence.UserProfileRepository;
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
 * Wave-1 new-vote regressions: concurrent claim/complete losers get
 * a clean 409 (never a raw 500), delegate-to-self is rejected,
 * abandoned tasks report state=abandoned, and completing with a
 * gateway value matching no outgoing flow is a clean 400.
 */
@SpringBootTest
class WorkTasksDevRound1NewVoteTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "work-newvote-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        java.util.List<String> fixtureUsers =
                new java.util.ArrayList<>(java.util.List.of("alice", "bob"));
        for (int round = 0; round < 4; round++) {
            for (int i = 0; i < 10; i++) {
                fixtureUsers.add("claimer-" + round + "-" + i);
            }
        }
        for (String userId : fixtureUsers) {
            UserProfile profile = new UserProfile();
            profile.setTenantId(tenant);
            profile.setUserId(userId);
            profile.setDisplayName(userId);
            profile.setActive(true);
            users.save(profile);
        }
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder b, String user) {
        return b.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", "access-forms");
    }

    private JsonNode postJson(String url, String user, String body)
            throws Exception {
        return mapper.readTree(mvc.perform(as(post(url), user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private int actionStatus(String taskId, String user, String body)
            throws Exception {
        return mvc.perform(as(post("/api/work/tasks/" + taskId
                        + "/actions"), user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse().getStatus();
    }

    private String createTask(String name, String assignee)
            throws Exception {
        String body = assignee == null
                ? "{\"name\":\"" + name + "\"}"
                : "{\"name\":\"" + name + "\",\"assignee\":\""
                        + assignee + "\"}";
        return postJson("/api/work/tasks", "alice", body)
                .path("taskId").asText();
    }

    @Test
    void concurrentClaimLosersGet409Never500() throws Exception {
        for (int round = 0; round < 4; round++) {
            String taskId = createTask(
                    "army-work-tasks-dev claim race " + round, null);
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                String user = "claimer-" + round + "-" + i;
                calls.add(() -> mvc.perform(as(post(
                                "/api/work/tasks/" + taskId + "/claim"),
                                user))
                        .andReturn().getResponse().getStatus());
            }
            List<Integer> statuses = new ArrayList<>();
            try (var pool = Executors.newFixedThreadPool(10)) {
                for (var future : pool.invokeAll(calls)) {
                    statuses.add(future.get());
                }
            }
            assertThat(statuses.stream().filter(s -> s == 200).count())
                    .as("round %s statuses %s", round, statuses)
                    .isEqualTo(1);
            assertThat(statuses)
                    .as("round %s statuses %s", round, statuses)
                    .allMatch(s -> s == 200 || s == 409);
        }
    }

    @Test
    void concurrentCompleteLosersGet409Never500() throws Exception {
        for (int round = 0; round < 3; round++) {
            String taskId = createTask(
                    "army-work-tasks-dev complete race " + round,
                    "alice");
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                calls.add(() -> actionStatus(taskId, "alice",
                        "{\"action\":\"complete\"}"));
            }
            List<Integer> statuses = new ArrayList<>();
            try (var pool = Executors.newFixedThreadPool(6)) {
                for (var future : pool.invokeAll(calls)) {
                    statuses.add(future.get());
                }
            }
            assertThat(statuses.stream().filter(s -> s == 200).count())
                    .as("round %s statuses %s", round, statuses)
                    .isEqualTo(1);
            assertThat(statuses)
                    .as("round %s statuses %s", round, statuses)
                    .allMatch(s -> s == 200 || s == 409);
        }
    }

    @Test
    void delegateToSelfIs400AndStateUnchanged() throws Exception {
        String taskId = createTask(
                "army-work-tasks-dev delegate self", "alice");
        String body = mvc.perform(as(post("/api/work/tasks/" + taskId
                        + "/actions"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"delegate\","
                                + "\"assignee\":\"alice\"}"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("WORK_TASK_INVALID")
                .doesNotContain("\"path\"", "\"timestamp\"");
        JsonNode detail = mapper.readTree(mvc.perform(as(get(
                        "/api/work/tasks/" + taskId), "alice"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode task = detail.path("task");
        assertThat(task.path("assignee").asText()).isEqualTo("alice");
        assertThat(task.path("delegationState").isNull()
                || task.path("delegationState").asText().isBlank())
                .isTrue();
        // Completing afterwards really completes (no PENDING trap).
        JsonNode done = postJson("/api/work/tasks/" + taskId
                + "/actions", "alice", "{\"action\":\"complete\"}");
        assertThat(done.path("completed").asBoolean()).isTrue();
    }

    @Test
    void abandonedTaskDetailReportsAbandonedNotCompleted()
            throws Exception {
        String taskId = createTask(
                "army-work-tasks-dev abandoned", "alice");
        postJson("/api/work/tasks/" + taskId + "/actions", "alice",
                "{\"action\":\"abandon\",\"reason\":\"no longer"
                        + " needed\"}");
        JsonNode detail = mapper.readTree(mvc.perform(as(get(
                        "/api/work/tasks/" + taskId), "alice"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(detail.path("task").path("state").asText())
                .isEqualTo("abandoned");
        assertThat(detail.path("task").path("status").asText())
                .isEqualTo("abandoned");
        String body = mvc.perform(as(post("/api/work/tasks/" + taskId
                        + "/actions"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"complete\"}"))
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("abandoned")
                .doesNotContain("already completed");
    }


    /**
     * Gateway fixture without an attached form: completing the sample
     * process task with an outcome the form does not declare is now a
     * 422 form-validation error before the gateway is reached (the
     * /actions endpoint is not a form-validation back door), and the
     * sample assignee is redacted from outsider list rows. A formless
     * process assigned to alice reaches the gateway itself (GEN-6).
     */
    private String startGatewayTask(String key) {
        repositoryService.createDeployment().tenantId(tenant)
                .addString(key + ".bpmn20.xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                                     xmlns:flowable="http://flowable.org/bpmn"
                                     targetNamespace="http://example.com/spike">
                          <process id="%s" isExecutable="true">
                            <startEvent id="start"/>
                            <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                            <userTask id="review" name="Review"
                                      flowable:assignee="alice"/>
                            <sequenceFlow id="f2" sourceRef="review" targetRef="decision"/>
                            <exclusiveGateway id="decision"/>
                            <sequenceFlow id="fApprove" sourceRef="decision"
                                          targetRef="approvedEnd">
                              <conditionExpression xsi:type="tFormalExpression">${outcome == 'approve'}</conditionExpression>
                            </sequenceFlow>
                            <sequenceFlow id="fReject" sourceRef="decision"
                                          targetRef="rejectedEnd">
                              <conditionExpression xsi:type="tFormalExpression">${outcome == 'reject'}</conditionExpression>
                            </sequenceFlow>
                            <endEvent id="approvedEnd"/>
                            <endEvent id="rejectedEnd"/>
                          </process>
                        </definitions>
                        """.formatted(key))
                .deploy();
        String processInstanceId = runtimeService
                .startProcessInstanceByKeyAndTenantId(key, tenant).getId();
        return taskService.createTaskQuery()
                .processInstanceId(processInstanceId).singleResult().getId();
    }

    @Test
    void completeWithUnmatchedGatewayValueIsClean400()
            throws Exception {
        String taskId = startGatewayTask("gatewayNewVoteProcess");
        String actor = "alice";
        String body = mvc.perform(as(post("/api/work/tasks/" + taskId
                        + "/actions"), actor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"complete\","
                                + "\"variables\":{\"outcome\":"
                                + "\"approved\"}}"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("WORK_TASK_INVALID")
                .doesNotContain("\"path\"", "\"timestamp\"",
                        "Internal Server Error", "sequence flow");
        // Rollback held: completing with a matching value works.
        assertThat(actionStatus(taskId, actor,
                "{\"action\":\"complete\",\"outcome\":\"approve\"}"))
                .isEqualTo(200);
    }
}
