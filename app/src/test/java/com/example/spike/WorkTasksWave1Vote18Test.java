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
 * Wave1 dev round1 vote set (18 findings): backend regressions for
 * runtime-1/2, adv-1/2/3/4/6. UI findings verified in browser.
 */
@SpringBootTest
class WorkTasksWave1Vote18Test {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "work-vote18-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String userId : new String[] {
                "olivia", "manager1", "alice", "bob", "mallory"}) {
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

    private String createTask(String user, String body) throws Exception {
        return postJson("/api/work/tasks", user, body)
                .get("taskId").asText();
    }

    private JsonNode action(String taskId, String user, String body)
            throws Exception {
        return postJson("/api/work/tasks/" + taskId + "/actions",
                user, body);
    }

    @Test void delegateUnclaimReturnsCleanPoolThenComplete()
            throws Exception {
        String id = createTask("olivia",
                "{\"name\":\"army-work-tasks-dev pool\","
                        + "\"assignee\":\"olivia\"}");
        action(id, "olivia",
                "{\"action\":\"delegate\",\"assignee\":\"manager1\"}");
        action(id, "manager1", "{\"action\":\"unclaim\"}");
        JsonNode detail = getJson("/api/work/tasks/" + id, "manager1");
        assertThat(detail.get("task").get("assignee").isNull()).isTrue();
        assertThat(detail.get("task").get("owner").isNull()).isTrue();
        assertThat(detail.get("task").get("delegationState").isNull())
                .isTrue();
        postJson("/api/work/tasks/" + id + "/claim", "manager1", "{}");
        JsonNode done = action(id, "manager1",
                "{\"action\":\"complete\"}");
        assertThat(done.get("completed").asBoolean()).isTrue();
        assertThat(done.get("resolved").asBoolean()).isFalse();
    }

    @Test void explicitResolveReturnsToOwner() throws Exception {
        String id = createTask("olivia",
                "{\"name\":\"army-work-tasks-dev resolve\","
                        + "\"assignee\":\"olivia\"}");
        // Resolve on a non-delegated task is a clean 400.
        mvc.perform(as(post("/api/work/tasks/" + id + "/actions"),
                        "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"resolve\"}"))
                .andExpect(status().isBadRequest());
        action(id, "olivia",
                "{\"action\":\"delegate\",\"assignee\":\"manager1\"}");
        JsonNode resolved = action(id, "manager1",
                "{\"action\":\"resolve\"}");
        assertThat(resolved.get("resolved").asBoolean()).isTrue();
        assertThat(resolved.get("completed").asBoolean()).isFalse();
        assertThat(resolved.get("assignee").asText())
                .isEqualTo("olivia");
    }

    @Test void outsiderDetailRedactedAndFormForbidden()
            throws Exception {
        String id = createTask("alice",
                "{\"name\":\"army-work-tasks-dev secret\","
                        + "\"assignee\":\"alice\"}");
        action(id, "alice",
                "{\"action\":\"save\",\"variables\":"
                        + "{\"salary\":99999}}");
        JsonNode detail = getJson("/api/work/tasks/" + id, "mallory");
        assertThat(detail.get("variables").size()).isZero();
        assertThat(detail.get("people").get("assignee").isNull())
                .isTrue();
        assertThat(detail.get("history").size()).isZero();
        assertThat(detail.get("subtasks").size()).isZero();
        assertThat(detail.toString()).doesNotContain("99999");
        // Form endpoint: sample case task with a form, outsider 403.
        postJson("/api/work/sample-case/start", "olivia", "{}");
        JsonNode tasks = getJson("/api/work/tasks?filter=open",
                "olivia");
        String formTaskId = null;
        for (JsonNode item : tasks.get("items")) {
            if (!item.get("formKey").isNull()) {
                formTaskId = item.get("taskId").asText();
                break;
            }
        }
        assertThat(formTaskId).isNotNull();
        mvc.perform(as(get("/api/forms/tasks/" + formTaskId),
                        "mallory"))
                .andExpect(status().isForbidden());
        // Abandoned detail: deleteReason hidden from outsider.
        String gone = createTask("alice",
                "{\"name\":\"army-work-tasks-dev gone\","
                        + "\"assignee\":\"alice\"}");
        action(gone, "alice",
                "{\"action\":\"abandon\",\"reason\":\"secret reason\"}");
        JsonNode historic = getJson("/api/work/tasks/" + gone,
                "mallory");
        assertThat(historic.get("task").get("deleteReason").isNull())
                .isTrue();
        assertThat(historic.get("history").size()).isZero();
        assertThat(historic.toString())
                .doesNotContain("secret reason");
    }

    @Test void nonCandidateCannotCommentOrListDocuments()
            throws Exception {
        String id = createTask("olivia",
                "{\"name\":\"army-work-tasks-dev pool cand\"}");
        postJson("/api/work/tasks/" + id + "/watchers", "olivia",
                "{\"userId\":\"alice\",\"type\":\"candidate\"}");
        mvc.perform(as(post("/api/work/tasks/" + id + "/comments"),
                        "mallory")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hi\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/work/tasks/" + id + "/comments"),
                        "mallory"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/work/tasks/" + id + "/documents"),
                        "mallory"))
                .andExpect(status().isForbidden());
        // Candidate still can read comments.
        mvc.perform(as(get("/api/work/tasks/" + id + "/comments"),
                        "alice"))
                .andExpect(status().isOk());
    }

    @Test void invalidVariableKeysAndFieldTypesAre400()
            throws Exception {
        String id = createTask("alice",
                "{\"name\":\"army-work-tasks-dev validate\","
                        + "\"assignee\":\"alice\"}");
        mvc.perform(as(post("/api/work/tasks/" + id + "/actions"),
                        "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"save\",\"variables\":"
                                + "{\"\":\"x\"}}"))
                .andExpect(status().isBadRequest());
        String longKey = "k".repeat(300);
        mvc.perform(as(post("/api/work/tasks/" + id + "/actions"),
                        "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"save\",\"variables\":{\""
                                + longKey + "\":\"x\"}}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/work/tasks"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":123}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/work/tasks"), "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ok\",\"assignee\":123}"))
                .andExpect(status().isBadRequest());
    }

    @Test void cascadeCompleteNamesActualActor() throws Exception {
        String parent = createTask("alice",
                "{\"name\":\"army-work-tasks-dev parent\","
                        + "\"assignee\":\"alice\"}");
        String sub = postJson(
                "/api/work/tasks/" + parent + "/subtasks", "alice",
                "{\"name\":\"army-work-tasks-dev sub\","
                        + "\"assignee\":\"bob\"}").get("taskId").asText();
        action(parent, "alice", "{\"action\":\"complete\"}");
        JsonNode detail = getJson("/api/work/tasks/" + sub, "bob");
        assertThat(detail.get("task").get("completedBy").asText())
                .isEqualTo("alice");
        boolean completedEvent = false;
        for (JsonNode event : detail.get("history")) {
            if ("USER_TASK_COMPLETED".equals(
                    event.get("type").asText())
                    && "alice".equals(event.get("userId").asText())) {
                completedEvent = true;
            }
        }
        assertThat(completedEvent).isTrue();
    }
}
