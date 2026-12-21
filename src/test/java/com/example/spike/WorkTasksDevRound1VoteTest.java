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

/** Dev round 1 (new vote) regressions for Work/Tasks findings. */
@SpringBootTest
class WorkTasksDevRound1VoteTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "work-dev-r1-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String userId : new String[] {"alice", "bob", "carol"}) {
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

    private JsonNode getJson(String url, String user) throws Exception {
        return mapper.readTree(mvc.perform(as(get(url), user))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private String createTask(String name, String assignee) throws Exception {
        String body = assignee == null
                ? "{\"name\":\"" + name + "\"}"
                : "{\"name\":\"" + name + "\",\"assignee\":\""
                        + assignee + "\"}";
        return postJson("/api/work/tasks", "alice", body)
                .path("taskId").asText();
    }

    @Test
    void abandonRequiresReasonAndValidationCodes() throws Exception {
        String taskId = createTask("army-work-tasks-dev abandon", "alice");
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/actions"),
                        "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"abandon\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("WORK_TASK_INVALID"));
        mvc.perform(as(post("/api/work/tasks"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("WORK_TASK_INVALID"));
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/actions"),
                        "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"explode\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("WORK_TASK_INVALID"));
        mvc.perform(as(get("/api/work/tasks?filter=bogus"), "alice"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("WORK_TASK_FILTER_INVALID"));
    }

    @Test
    void watcherActionRemoveAndBogus() throws Exception {
        String taskId = createTask("army-work-tasks-dev watcher", "alice");
        postJson("/api/work/tasks/" + taskId + "/watchers", "alice",
                "{\"userId\":\"bob\",\"type\":\"candidate\"}");
        JsonNode afterRemove = postJson(
                "/api/work/tasks/" + taskId + "/watchers", "alice",
                "{\"userId\":\"bob\",\"action\":\"remove\","
                        + "\"type\":\"candidate\"}");
        assertThat(afterRemove.path("people").path("candidateUsers")
                .toString()).doesNotContain("bob");
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/watchers"),
                        "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"carol\","
                                + "\"action\":\"explode\"}"))
                .andExpect(status().isBadRequest());
        JsonNode detail = getJson("/api/work/tasks/" + taskId, "alice");
        assertThat(detail.path("people").toString())
                .doesNotContain("carol");
    }

    @Test
    void documentUrlSchemeAllowlist() throws Exception {
        String taskId = createTask("army-work-tasks-dev doc", "alice");
        for (String url : new String[] {
                "javascript:alert(1)", "data:text/html,hi",
                "file:///etc/passwd", "//evil.example/x"}) {
            mvc.perform(as(post("/api/work/tasks/" + taskId
                            + "/documents"), "alice")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"d\",\"url\":\"" + url
                                    + "\"}"))
                    .andExpect(status().isBadRequest());
        }
        postJson("/api/work/tasks/" + taskId + "/documents", "alice",
                "{\"name\":\"ok\",\"url\":\"https://example.com/a\"}");
    }

    @Test
    void completedMutationIs409AndHistoryTyped() throws Exception {
        String taskId = createTask("army-work-tasks-dev hist", "alice");
        postJson("/api/work/tasks/" + taskId + "/actions", "alice",
                "{\"action\":\"rename\",\"name\":"
                        + "\"army-work-tasks-dev hist2\"}");
        postJson("/api/work/tasks/" + taskId + "/actions", "alice",
                "{\"action\":\"priority\",\"priority\":77}");
        postJson("/api/work/tasks/" + taskId + "/actions", "alice",
                "{\"action\":\"dueDate\","
                        + "\"dueDate\":\"2026-12-25T00:00:00Z\"}");
        postJson("/api/work/tasks/" + taskId + "/actions", "alice",
                "{\"action\":\"reassign\",\"assignee\":\"bob\"}");
        postJson("/api/work/tasks/" + taskId + "/watchers", "alice",
                "{\"userId\":\"carol\",\"type\":\"candidate\"}");
        postJson("/api/work/tasks/" + taskId + "/actions", "bob",
                "{\"action\":\"complete\"}");
        JsonNode detail = getJson("/api/work/tasks/" + taskId, "alice");
        String history = detail.path("history").toString();
        assertThat(history).contains("USER_TASK_CREATED",
                "USER_TASK_NAME_CHANGED", "USER_TASK_PRIORITY_CHANGED",
                "USER_TASK_DUEDATE_CHANGED",
                "USER_TASK_ASSIGNEE_CHANGED",
                "USER_TASK_IDENTITY_LINK_ADDED",
                "USER_TASK_COMPLETED", "\"userId\":\"alice\"",
                "\"userId\":\"bob\"");
        for (String body : new String[] {
                "{\"action\":\"complete\"}",
                "{\"action\":\"rename\",\"name\":\"x\"}",
                "{\"action\":\"abandon\",\"reason\":\"x\"}"}) {
            mvc.perform(as(post("/api/work/tasks/" + taskId
                            + "/actions"), "alice")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.errorCode")
                            .value("WORK_TASK_COMPLETED"));
        }
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/comments"),
                        "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hi\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void candidateSeesForMeAndSearchCountsKeepTotals() throws Exception {
        String taskId = createTask("army-work-tasks-dev cand", null);
        postJson("/api/work/tasks/" + taskId + "/watchers", "alice",
                "{\"userId\":\"bob\",\"type\":\"candidate\"}");
        JsonNode bobMine = getJson(
                "/api/work/tasks?filter=mine&size=20", "bob");
        assertThat(bobMine.path("total").asInt()).isGreaterThanOrEqualTo(1);
        JsonNode searched = getJson(
                "/api/work/tasks?filter=mine&size=20&q=zzz-no-hit-qa",
                "alice");
        assertThat(searched.path("counts").path("open").asInt()).isZero();
        assertThat(searched.path("totalCounts").path("open").asInt())
                .isGreaterThanOrEqualTo(1);
    }
}
