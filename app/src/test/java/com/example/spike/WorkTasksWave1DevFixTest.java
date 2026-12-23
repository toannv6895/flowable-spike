package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * Wave-1 dev-fix regressions: unknown API route answers the clean
 * {errorCode,message} contract (runtime-2), a caller outside the
 * tenant directory is refused (adv-1), save/complete variables and
 * outcome are type/size validated (adv-2), and completing with a
 * gateway value matching no outgoing flow is a clean 400 (GEN-6).
 */
@SpringBootTest
class WorkTasksWave1DevFixTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "work-devfix-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        UserProfile profile = new UserProfile();
        profile.setTenantId(tenant);
        profile.setUserId("alice");
        profile.setDisplayName("alice");
        profile.setActive(true);
        users.save(profile);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder b, String user) {
        return b.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", "access-forms");
    }

    private String createTask() throws Exception {
        String body = mvc.perform(as(post("/api/work/tasks"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"army-work-tasks-dev-fix\","
                                + "\"assignee\":\"alice\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = mapper.readTree(body);
        String id = node.path("taskId").asText();
        if (id.isBlank()) {
            id = node.path("id").asText();
        }
        assertThat(id).isNotBlank();
        return id;
    }

    private int actionStatus(String taskId, String body)
            throws Exception {
        return mvc.perform(as(post("/api/work/tasks/" + taskId
                        + "/actions"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void unknownApiRouteIsClean404() throws Exception {
        String body = mvc.perform(as(get("/api/form/tasks/nope"), "alice"))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"errorCode\"")
                .contains("\"message\"")
                .doesNotContain("\"timestamp\"", "\"path\"",
                        "\"error\"");
    }

    @Test
    void ghostCallerOutsideDirectoryIsRefused() throws Exception {
        mvc.perform(as(get("/api/work/tasks"), "ghost-xyz"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/work/tasks"), "ghost-xyz")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"army-work-tasks-dev-ghost\"}"))
                .andExpect(status().isForbidden());
        // Directory member still works.
        mvc.perform(as(get("/api/work/tasks"), "alice"))
                .andExpect(status().isOk());
    }

    @Test
    void variablesAndOutcomeAreValidated() throws Exception {
        String taskId = createTask();
        // variables not an object: 400, not silent saved:false.
        assertThat(actionStatus(taskId,
                "{\"action\":\"save\",\"variables\":\"evil\"}"))
                .isEqualTo(400);
        // Oversized blob: 400.
        String blob = "x".repeat(2_000_000);
        assertThat(actionStatus(taskId,
                "{\"action\":\"save\",\"variables\":{\"blob\":\""
                        + blob + "\"}}"))
                .isEqualTo(400);
        // Outcome not a string: 400 and task stays open.
        assertThat(actionStatus(taskId,
                "{\"action\":\"complete\",\"outcome\":{\"x\":1}}"))
                .isEqualTo(400);
        // Normal save + complete still work.
        assertThat(actionStatus(taskId,
                "{\"action\":\"save\",\"variables\":{\"note\":\"ok\"}}"))
                .isEqualTo(200);
        assertThat(actionStatus(taskId,
                "{\"action\":\"complete\",\"outcome\":\"done\"}"))
                .isEqualTo(200);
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
    void unmatchedGatewayValueIsClean400() throws Exception {
        String taskId = startGatewayTask("gatewayDevFixProcess");
        String actor = "alice";
        String body = mvc.perform(as(post("/api/work/tasks/" + taskId
                        + "/actions"), actor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"complete\","
                                + "\"outcome\":\"approved\"}"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("WORK_TASK_INVALID")
                .doesNotContain("\"path\"", "\"timestamp\"",
                        "Internal Server Error", "sequence flow");
        // Rollback held: matching value completes.
        int ok = mvc.perform(as(post("/api/work/tasks/" + taskId
                        + "/actions"), actor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"complete\","
                                + "\"outcome\":\"approve\"}"))
                .andReturn().getResponse().getStatus();
        assertThat(ok).isEqualTo(200);
    }
}
