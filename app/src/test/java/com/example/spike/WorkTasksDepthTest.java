package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class WorkTasksDepthTest {
    @Autowired private WebApplicationContext context;
    @Autowired private com.example.spike.org.infrastructure.persistence.UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private final String tenant = "work-depth-" + System.nanoTime();

    @BeforeEach void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        seedUsers("olivia", "director1", "manager1");
    }

    // Directory seed (wave1b runtime-1): assignee/watcher must be
    // known users of the tenant, fail-closed.
    private void seedUsers(String... userIds) {
        for (String userId : userIds) {
            if (users.findByTenantIdAndUserId(tenant, userId)
                    .isEmpty()) {
                var profile = new com.example.spike.org.infrastructure
                        .persistence.UserProfile();
                profile.setTenantId(tenant);
                profile.setUserId(userId);
                profile.setDisplayName(userId);
                profile.setActive(true);
                users.save(profile);
            }
        }
    }


    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder b, String user) {
        return b.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", "access-forms");
    }

    @Test void filtersActionsTabsAndTenantIsolation() throws Exception {
        mockMvc.perform(as(post("/api/work/sample-case/start"), "olivia"))
                .andExpect(status().isOk());
        String body = mockMvc.perform(as(get("/api/work/tasks")
                        .param("filter", "open"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.open").isNumber())
                .andReturn().getResponse().getContentAsString();
        var items = mapper.readTree(body).get("items");
        assertThat(items.size()).isGreaterThan(0);
        String taskId = items.get(0).get("taskId").asText();

        mockMvc.perform(as(get("/api/work/tasks/" + taskId), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people").exists())
                .andExpect(jsonPath("$.history[0].type").value("USER_TASK_CREATED"))
                .andExpect(jsonPath("$.audit").doesNotExist());
        // other tenant 404
        mockMvc.perform(get("/api/work/tasks/" + taskId)
                        .header("X-User", "olivia").header("X-Tenant", "other-tenant-xyz")
                        .header("X-Groups", "access-forms"))
                .andExpect(status().isNotFound());
        // comment + mention, subtask, document, watcher
        mockMvc.perform(as(post("/api/work/tasks/" + taskId + "/comments"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hi @manager1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mentions[0]").value("manager1"));
        String sub = mockMvc.perform(as(post("/api/work/tasks/" + taskId + "/subtasks"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Check docs\",\"assignee\":\"olivia\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String subId = mapper.readTree(sub).get("taskId").asText();
        mockMvc.perform(as(post("/api/work/tasks/" + subId + "/actions"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"complete\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completed").value(true));
        mockMvc.perform(as(post("/api/work/tasks/" + taskId + "/documents"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"a.txt\",\"contentType\":\"text/plain\","
                                + "\"contentBase64\":\"aGk=\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post("/api/work/tasks/" + taskId + "/watchers"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"director1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.people.watchers[0]").value("director1"));
        // save, priority, due, delegate, abandon
        for (String payload : new String[] {
                "{\"action\":\"save\",\"variables\":{\"note\":\"draft\"}}",
                "{\"action\":\"priority\",\"priority\":80}",
                "{\"action\":\"dueDate\",\"dueDate\":\"2026-12-20T00:00:00Z\"}",
                "{\"action\":\"reassign\",\"assignee\":\"olivia\"}",
                "{\"action\":\"unclaim\"}"}) {
            mockMvc.perform(as(post("/api/work/tasks/" + taskId + "/actions"), "olivia")
                    .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isOk());
        }
        // Wave-1 authz: abandon needs assignee/owner/admin, so
        // claim the unclaimed task back before abandoning it.
        mockMvc.perform(as(post("/api/work/tasks/" + taskId + "/claim"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(post("/api/work/tasks/" + taskId + "/actions"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"abandon\",\"reason\":\"test cleanup\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.abandoned").value(true));
        // "Created by me" is not a task filter [observed-demo].
        mockMvc.perform(as(get("/api/work/tasks").param("filter", "createdByMe"), "olivia"))
                .andExpect(status().isBadRequest());
        // filters respond with counts
        for (String f : new String[] {"mine", "unassigned", "completed", "all"}) {
            mockMvc.perform(as(get("/api/work/tasks").param("filter", f), "olivia"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.filter").value(f));
        }
    }
}
