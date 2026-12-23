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
 * Wave-1 dev round 2 regressions (qa-adversarial): watcher history
 * must distinguish add/remove, record no no-op and carry no
 * technical prefix; completed detail completedBy must match the
 * actor in history.
 */
@SpringBootTest
class WorkTasksDevRound2RegressionTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "work-dev2-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String userId : new String[] {"alice", "bob"}) {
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

    private String createTask(String name, String assignee)
            throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"" + name + "\",\"assignee\":\""
                        + assignee + "\"}");
        return task.path("taskId").asText();
    }

    @Test
    void watcherHistoryDistinguishesAddRemoveAndSkipsNoOp()
            throws Exception {
        String taskId = createTask(
                "army-work-tasks-dev2 watcher", "alice");
        String watchers = "/api/work/tasks/" + taskId + "/watchers";
        // Remove an absent participant: no-op, no history line.
        postJson(watchers, "alice",
                "{\"userId\":\"bob\",\"remove\":true,"
                        + "\"type\":\"participant\"}");
        postJson(watchers, "alice",
                "{\"userId\":\"bob\",\"type\":\"participant\"}");
        // Re-adding the same participant: no-op too.
        postJson(watchers, "alice",
                "{\"userId\":\"bob\",\"type\":\"participant\"}");
        postJson(watchers, "alice",
                "{\"userId\":\"bob\",\"remove\":true,"
                        + "\"type\":\"participant\"}");

        JsonNode history = getJson("/api/work/tasks/" + taskId, "alice")
                .path("history");
        java.util.List<String> identityLines = new java.util.ArrayList<>();
        for (JsonNode entry : history) {
            String type = entry.path("type").asText();
            if (type.contains("IDENTITY_LINK")) {
                identityLines.add(type + "|"
                        + entry.path("detail").asText());
            }
        }
        assertThat(identityLines).containsExactly(
                "USER_TASK_IDENTITY_LINK_ADDED|bob",
                "USER_TASK_IDENTITY_LINK_REMOVED|bob");
    }

    @Test
    void completedByMatchesHistoryActor() throws Exception {
        // Candidate claims then completes an ad-hoc task: the
        // engine historic completedBy is null for standalone
        // tasks, detail must still name the completer.
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev2 cand-claim\"}");
        String taskId = task.path("taskId").asText();
        postJson("/api/work/tasks/" + taskId + "/claim", "bob", "{}");
        postJson("/api/work/tasks/" + taskId + "/actions", "bob",
                "{\"action\":\"complete\"}");

        JsonNode detail = getJson("/api/work/tasks/" + taskId, "bob");
        assertThat(detail.path("task").path("state").asText())
                .isEqualTo("completed");
        assertThat(detail.path("task").path("completedBy").asText())
                .isEqualTo("bob");
        String historyActor = null;
        for (JsonNode entry : detail.path("history")) {
            if ("USER_TASK_COMPLETED".equals(
                    entry.path("type").asText())) {
                historyActor = entry.path("userId").asText();
            }
        }
        assertThat(historyActor).isEqualTo("bob");
    }
}
