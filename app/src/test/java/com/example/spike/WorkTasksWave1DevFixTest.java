package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

    @Test
    void unmatchedGatewayValueIsClean400() throws Exception {
        mvc.perform(as(post("/api/work/sample-process/deploy"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        String startedBody = mvc.perform(as(post(
                        "/api/work/definitions/process/"
                                + "loanApprovalSample/start"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"applicant\":\"Alice\","
                                + "\"amount\":1000,"
                                + "\"loanType\":\"personal\","
                                + "\"confirmed\":true}}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode started = mapper.readTree(startedBody);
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
        String actor = assignee == null || assignee.isBlank()
                ? "alice" : assignee;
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
