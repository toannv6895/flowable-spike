package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
 * Wave-1 dev round 1 (vote set: runtime-2/3, ui-1..6, adv-1/2)
 * backend regressions: draft save keeps internal metadata out of
 * task variables, a seed user of one tenant cannot read/write
 * another tenant, and a description change leaves typed history.
 */
@SpringBootTest
class WorkTasksDevRound1bTest {
    @Autowired private WebApplicationContext context;
    @Autowired private TaskService taskService;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder b, String user,
            String tenant) {
        return b.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", "access-forms,approvers");
    }

    private JsonNode call(AbstractMockHttpServletRequestBuilder b,
            String user, String tenant, String body) throws Exception {
        var request = as(b, user, tenant)
                .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.content(body);
        }
        String text = mvc.perform(request)
                .andReturn().getResponse().getContentAsString();
        return text.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(text);
    }

    private String createOliviaTask(String name) throws Exception {
        JsonNode created = call(post("/api/work/tasks"), "olivia",
                "default",
                "{\"name\":\"" + name + "\",\"assignee\":\"olivia\"}");
        String id = created.path("taskId").asText();
        assertThat(id).isNotBlank();
        return id;
    }

    private void abandon(String taskId) throws Exception {
        call(post("/api/work/tasks/" + taskId + "/actions"), "olivia",
                "default",
                "{\"action\":\"abandon\",\"reason\":\"test cleanup\"}");
    }

    @Test
    void draftSaveKeepsMetadataOutOfVariables() throws Exception {
        String taskId = createOliviaTask("army-work-tasks-dev-draft");
        try {
            JsonNode saved = call(
                    post("/api/work/tasks/" + taskId + "/actions"),
                    "olivia", "default",
                    "{\"action\":\"save\",\"variables\":"
                            + "{\"amount\":777,\"note\":\"n\","
                            + "\"draftSavedAt\":\"client-sent\"}}");
            assertThat(saved.path("saved").asBoolean()).isTrue();
            // Response metadata still tells the UI when it saved.
            assertThat(saved.path("draftSavedAt").asText()).isNotBlank();
            assertThat(taskService.getVariablesLocal(taskId))
                    .containsEntry("amount", 777)
                    .containsEntry("note", "n")
                    .doesNotContainKey("draftSavedAt");
        } finally {
            abandon(taskId);
        }
    }

    @Test
    void seedUserCannotCrossTenant() throws Exception {
        // other-tenant-user belongs to tenant "other", not "default".
        mvc.perform(as(get("/api/work/tasks?filter=open"),
                        "other-tenant-user", "default"))
                .andExpect(status().isForbidden());
        mvc.perform(as(post("/api/work/tasks"),
                        "other-tenant-user", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"army-work-tasks-dev-x\","
                                + "\"assignee\":\"olivia\"}"))
                .andExpect(status().isForbidden());
        // Reverse direction: olivia (default) into "other".
        mvc.perform(as(get("/api/work/tasks?filter=open"),
                        "olivia", "other"))
                .andExpect(status().isForbidden());
        // Own tenant still works both ways.
        mvc.perform(as(get("/api/work/tasks?filter=open"),
                        "other-tenant-user", "other"))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/work/tasks?filter=open"),
                        "olivia", "default"))
                .andExpect(status().isOk());
    }

    @Test
    void descriptionChangeLeavesTypedHistory() throws Exception {
        String taskId = createOliviaTask("army-work-tasks-dev-desc");
        try {
            call(post("/api/work/tasks/" + taskId + "/actions"),
                    "olivia", "default",
                    "{\"action\":\"description\","
                            + "\"description\":\"army-new-desc\"}");
            JsonNode detail = call(get("/api/work/tasks/" + taskId),
                    "olivia", "default", null);
            assertThat(detail.path("task").path("description").asText())
                    .isEqualTo("army-new-desc");
            boolean recorded = false;
            for (JsonNode entry : detail.path("history")) {
                if ("USER_TASK_DESCRIPTION_CHANGED".equals(
                        entry.path("type").asText())) {
                    recorded = true;
                    assertThat(entry.path("userId").asText())
                            .isEqualTo("olivia");
                }
            }
            assertThat(recorded).isTrue();
        } finally {
            abandon(taskId);
        }
    }
}
