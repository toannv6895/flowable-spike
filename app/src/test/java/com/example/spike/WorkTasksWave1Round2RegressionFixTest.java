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
 * Wave-1 dev round 2 (regression vote): completed-task detail must
 * not fire a 404 quick-menu request (qa-ui-2), and outsider
 * redaction must be consistent across people, the task object and
 * list rows (adversarial-1).
 */
@SpringBootTest
class WorkTasksWave1Round2RegressionFixTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant =
            "army-work-tasks-dev2r-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String userId : new String[] {"alice", "mallory"}) {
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

    private JsonNode rowFor(JsonNode page, String taskId) {
        for (JsonNode item : page.path("items")) {
            if (taskId.equals(item.path("taskId").asText())) {
                return item;
            }
        }
        return null;
    }

    @Test
    void outsiderRedactionConsistentAndCompletedMenuIs200()
            throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev2r secret task\","
                        + "\"assignee\":\"alice\","
                        + "\"description\":\"secret-desc-xyz\"}");
        String taskId = task.path("taskId").asText();

        // Outsider detail: people AND task object redacted alike.
        JsonNode detail = getJson("/api/work/tasks/" + taskId, "mallory");
        assertThat(detail.path("people").path("assignee").isNull())
                .isTrue();
        assertThat(detail.path("people").path("owner").isNull())
                .isTrue();
        assertThat(detail.path("task").path("assignee").isNull())
                .isTrue();
        assertThat(detail.path("task").path("owner").isNull()).isTrue();
        assertThat(detail.path("task").path("description").isNull())
                .isTrue();
        assertThat(detail.path("task").path("candidateUsers").size())
                .isZero();
        // Status still says assigned so the UI does not offer Claim.
        assertThat(detail.path("task").path("status").asText())
                .isEqualTo("assigned");

        // Outsider list (open + all): same redaction on the row.
        for (String filter : new String[] {"open", "all"}) {
            JsonNode page = getJson(
                    "/api/work/tasks?filter=" + filter, "mallory");
            JsonNode row = rowFor(page, taskId);
            assertThat(row).as("row in filter " + filter).isNotNull();
            assertThat(row.path("assignee").isNull()).isTrue();
            assertThat(row.path("owner").isNull()).isTrue();
            assertThat(row.path("description").isNull()).isTrue();
            assertThat(row.path("status").asText())
                    .isEqualTo("assigned");
        }

        // The assignee still sees everything.
        JsonNode own = getJson("/api/work/tasks/" + taskId, "alice");
        assertThat(own.path("task").path("assignee").asText())
                .isEqualTo("alice");
        assertThat(own.path("task").path("description").asText())
                .isEqualTo("secret-desc-xyz");

        // Complete, then the detail's action menus answer 200 with
        // no items instead of 404 (both channels).
        postJson("/api/work/tasks/" + taskId + "/actions", "alice",
                "{\"action\":\"complete\"}");
        for (String channel : new String[] {"menu", "quick-menu"}) {
            JsonNode menu = mapper.readTree(mvc.perform(
                            as(get("/api/work/actions"), "alice")
                                    .param("scopeType", "task")
                                    .param("scopeId", taskId)
                                    .param("channel", channel))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString());
            assertThat(menu.path("items").size()).isZero();
        }

        // Historic outsider detail/list: people + task redacted too.
        JsonNode done = getJson("/api/work/tasks/" + taskId, "mallory");
        assertThat(done.path("people").path("assignee").isNull())
                .isTrue();
        assertThat(done.path("people").path("owner").isNull()).isTrue();
        assertThat(done.path("task").path("assignee").isNull())
                .isTrue();
        assertThat(done.path("task").path("description").isNull())
                .isTrue();
        JsonNode completedPage = getJson(
                "/api/work/tasks?filter=completed", "mallory");
        JsonNode doneRow = rowFor(completedPage, taskId);
        assertThat(doneRow).isNotNull();
        assertThat(doneRow.path("assignee").isNull()).isTrue();
        assertThat(doneRow.path("description").isNull()).isTrue();
    }
}
