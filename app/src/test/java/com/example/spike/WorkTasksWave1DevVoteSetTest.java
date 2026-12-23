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
 * Wave-1 dev round 1 (vote set runtime-1/2, ui-1..4/6, adv-1..4)
 * backend regressions: delegate by a non-owner assignee names who
 * the task returns to (adv-1), and a draft saved on a form-less
 * task reads back intact through detail (adv-2, save ⇔ read-back).
 */
@SpringBootTest
class WorkTasksWave1DevVoteSetTest {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "work-voteset-" + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String userId : new String[] {"alice", "bob", "mallory"}) {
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

    @Test
    void delegateByNonOwnerNamesReturnTo() throws Exception {
        // alice creates (owner), bob holds the task and delegates.
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev delegate-nonowner\","
                        + "\"assignee\":\"bob\"}");
        String taskId = task.path("taskId").asText();
        JsonNode delegated = postJson(
                "/api/work/tasks/" + taskId + "/actions", "bob",
                "{\"action\":\"delegate\",\"assignee\":\"mallory\"}");
        assertThat(delegated.path("delegatedTo").asText())
                .isEqualTo("mallory");
        // Resolve hands back to the owner [docs]; the response says
        // so up front instead of bob losing the task silently.
        assertThat(delegated.path("returnTo").asText()).isEqualTo("alice");
        assertThat(delegated.path("owner").asText()).isEqualTo("alice");
        JsonNode resolved = postJson(
                "/api/work/tasks/" + taskId + "/actions", "mallory",
                "{\"action\":\"complete\"}");
        assertThat(resolved.path("resolved").asBoolean()).isTrue();
        assertThat(resolved.path("assignee").asText()).isEqualTo("alice");
    }

    @Test
    void saveOnFormlessTaskReadsBackThroughDetail() throws Exception {
        JsonNode task = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev save-noform\","
                        + "\"assignee\":\"alice\"}");
        String taskId = task.path("taskId").asText();
        assertThat(task.path("formKey").isNull()).isTrue();
        String note = "x".repeat(3000);
        JsonNode saved = postJson(
                "/api/work/tasks/" + taskId + "/actions", "alice",
                "{\"action\":\"save\",\"variables\":{\"note\":\""
                        + note + "\"}}");
        assertThat(saved.path("saved").asBoolean()).isTrue();
        JsonNode detail = getJson("/api/work/tasks/" + taskId, "alice");
        assertThat(detail.path("variables").path("note").asText())
                .isEqualTo(note);
    }
}
