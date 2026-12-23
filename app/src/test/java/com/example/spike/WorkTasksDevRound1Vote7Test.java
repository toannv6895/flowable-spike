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
 * Wave1 dev round1 (7 voted findings): runtime-1 masked assignee
 * must not leak via claim 409, runtime-2 completed list/detail
 * completedBy agree, ui-7 sample loanType has a localized label.
 * UI findings ui-5/6, adversarial-1/2 verified in browser.
 */
@SpringBootTest
class WorkTasksDevRound1Vote7Test {
    @Autowired private WebApplicationContext context;
    @Autowired private UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "army-work-tasks-dev-r1v7-"
            + System.nanoTime();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String userId : new String[] {"olivia", "alice", "bob"}) {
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

    @Test void claimConflictDoesNotLeakMaskedAssignee()
            throws Exception {
        postJson("/api/work/sample-case/start", "alice", "{}");
        JsonNode open = mapper.readTree(mvc.perform(as(
                        get("/api/work/tasks"), "alice")
                        .param("filter", "open")
                        .param("q", "Review loan case"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode row = open.get("items").get(0);
        // Masked for the outsider, but status tells the truth.
        assertThat(row.get("assignee").isNull()).isTrue();
        assertThat(row.get("status").asText()).isEqualTo("assigned");
        String taskId = row.get("taskId").asText();
        String body = mvc.perform(as(
                        post("/api/work/tasks/" + taskId + "/claim"),
                        "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("olivia");
        assertThat(body).doesNotContain(taskId);
    }

    @Test void completedListAndDetailAgreeOnCompletedBy()
            throws Exception {
        String parent = postJson("/api/work/tasks", "alice",
                "{\"name\":\"army-work-tasks-dev-r1v7 parent\","
                        + "\"assignee\":\"alice\"}")
                .get("taskId").asText();
        String sub = postJson(
                "/api/work/tasks/" + parent + "/subtasks", "alice",
                "{\"name\":\"army-work-tasks-dev-r1v7 sub\","
                        + "\"assignee\":\"bob\"}")
                .get("taskId").asText();
        postJson("/api/work/tasks/" + parent + "/actions", "alice",
                "{\"action\":\"complete\"}");
        JsonNode detail = getJson("/api/work/tasks/" + sub, "bob");
        String detailBy = detail.get("task").get("completedBy")
                .asText();
        JsonNode list = mapper.readTree(mvc.perform(as(
                        get("/api/work/tasks"), "bob")
                        .param("filter", "completed")
                        .param("q", "army-work-tasks-dev-r1v7 sub"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(list.get("items").size()).isEqualTo(1);
        assertThat(list.get("items").get(0).get("completedBy")
                .asText()).isEqualTo(detailBy);
        assertThat(detailBy).isEqualTo("alice");
    }

    @Test void sampleLoanTypeHasLocalizedOption() throws Exception {
        // Seed form lives in the default tenant.
        JsonNode form = mapper.readTree(mvc.perform(
                        get("/api/forms/loanApplication")
                                .header("X-User", "olivia")
                                .header("X-Groups", "access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String json = form.toString();
        assertThat(json).contains("\"value\":\"personal\"");
        assertThat(json).contains("Cá nhân");
    }
}
