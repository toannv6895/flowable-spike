package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import tools.jackson.databind.JsonNode;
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

/**
 * Wave-1b dev round 1 (work-tasks vote): reassign while delegation
 * is PENDING hands the task over outright — the new assignee's
 * complete completes (with history), never a silent resolve back
 * to the old owner (adv-1); Work filter chips get mine/open
 * counts that ignore search + selected filter (ui-3).
 */
@SpringBootTest
class WorkTasksWave1bDevRound1Test {
    private static final String TENANT = "army-work-tasks-dev";
    @Autowired private WebApplicationContext context;
    @Autowired private com.example.spike.org.infrastructure.persistence.UserProfileRepository users;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        // Directory seed (wave1b runtime-1): assignee/delegatee
        // must be known users of the tenant, fail-closed.
        for (String userId : new String[] {"adv-a", "adv-b", "adv-c"}) {
            if (users.findByTenantIdAndUserId(TENANT, userId)
                    .isEmpty()) {
                var profile = new com.example.spike.org.infrastructure
                        .persistence.UserProfile();
                profile.setTenantId(TENANT);
                profile.setUserId(userId);
                profile.setDisplayName(userId);
                profile.setActive(true);
                users.save(profile);
            }
        }
    }

    private JsonNode call(AbstractMockHttpServletRequestBuilder b,
            String user, String tenant, String body) throws Exception {
        var request = b.header("X-User", user)
                .header("X-Tenant", tenant)
                .header("X-Groups", "access-forms,approvers")
                .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.content(body);
        }
        String text = mvc.perform(request)
                .andReturn().getResponse().getContentAsString();
        return text.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(text);
    }

    private String createDelegatedTask(String name) throws Exception {
        JsonNode created = call(post("/api/work/tasks"), "adv-a", TENANT,
                "{\"name\":\"" + name + "\",\"assignee\":\"adv-a\"}");
        String id = created.path("taskId").asText();
        assertThat(id).isNotBlank();
        JsonNode delegated = call(
                post("/api/work/tasks/" + id + "/actions"), "adv-a",
                TENANT,
                "{\"action\":\"delegate\",\"assignee\":\"adv-b\"}");
        assertThat(delegated.path("assignee").asText())
                .isEqualTo("adv-b");
        assertThat(delegated.path("owner").asText()).isEqualTo("adv-a");
        assertThat(delegated.path("delegationState").asText())
                .isEqualTo("PENDING");
        return id;
    }

    private void abandon(String taskId, String user) throws Exception {
        call(post("/api/work/tasks/" + taskId + "/actions"), user,
                TENANT,
                "{\"action\":\"abandon\",\"reason\":\"test cleanup\"}");
    }

    @Test
    void reassignWhilePendingHandsOverOutright() throws Exception {
        String id = createDelegatedTask(
                "army-work-tasks-dev-reassign-pending");
        boolean completed = false;
        try {
            JsonNode reassigned = call(
                    post("/api/work/tasks/" + id + "/actions"),
                    "adv-a", TENANT,
                    "{\"action\":\"reassign\",\"assignee\":\"adv-c\"}");
            assertThat(reassigned.path("assignee").asText())
                    .isEqualTo("adv-c");
            assertThat(reassigned.path("delegationState").isNull())
                    .isTrue();
            assertThat(reassigned.path("owner").isNull()).isTrue();

            JsonNode done = call(
                    post("/api/work/tasks/" + id + "/actions"),
                    "adv-c", TENANT, "{\"action\":\"complete\"}");
            completed = done.path("completed").asBoolean();
            assertThat(completed).isTrue();
            assertThat(done.path("resolved").asBoolean()).isFalse();

            JsonNode detail = call(get("/api/work/tasks/" + id),
                    "adv-c", TENANT, null);
            boolean assigneeChanged = false;
            boolean taskCompleted = false;
            for (JsonNode entry : detail.path("history")) {
                String type = entry.path("type").asText();
                if ("USER_TASK_ASSIGNEE_CHANGED".equals(type)
                        && "adv-c".equals(
                                entry.path("detail").asText())) {
                    assigneeChanged = true;
                }
                if ("USER_TASK_COMPLETED".equals(type)) {
                    taskCompleted = true;
                }
            }
            assertThat(assigneeChanged).isTrue();
            assertThat(taskCompleted).isTrue();
        } finally {
            if (!completed) {
                abandon(id, "adv-a");
            }
        }
    }

    @Test
    void reassignBlankWhilePendingThenClaimCompletes()
            throws Exception {
        String id = createDelegatedTask(
                "army-work-tasks-dev-reassign-blank");
        boolean completed = false;
        try {
            JsonNode pooled = call(
                    post("/api/work/tasks/" + id + "/actions"),
                    "adv-a", TENANT,
                    "{\"action\":\"reassign\",\"assignee\":\"\"}");
            assertThat(pooled.path("assignee").isNull()).isTrue();
            assertThat(pooled.path("delegationState").isNull())
                    .isTrue();
            assertThat(pooled.path("owner").isNull()).isTrue();

            call(post("/api/work/tasks/" + id + "/claim"), "adv-c",
                    TENANT, null);
            JsonNode done = call(
                    post("/api/work/tasks/" + id + "/actions"),
                    "adv-c", TENANT, "{\"action\":\"complete\"}");
            completed = done.path("completed").asBoolean();
            assertThat(completed).isTrue();
            assertThat(done.path("resolved").asBoolean()).isFalse();
        } finally {
            if (!completed) {
                abandon(id, "adv-a");
            }
        }
    }

    @Test
    void workFilterCountsIgnoreSearchAndSelectedFilter()
            throws Exception {
        JsonNode open = call(
                get("/api/work/instances?filter=open&start=0&size=5"),
                "olivia", "default", null);
        JsonNode mine = call(
                get("/api/work/instances?filter=mine&start=0&size=5"),
                "olivia", "default", null);
        JsonNode searched = call(get(
                "/api/work/instances?filter=open&start=0&size=5"
                        + "&q=army-no-such-work-zzz"),
                "olivia", "default", null);
        for (JsonNode page : java.util.List.of(open, mine, searched)) {
            assertThat(page.path("filterCounts").has("mine")).isTrue();
            assertThat(page.path("filterCounts").has("open")).isTrue();
        }
        int openCount = open.path("filterCounts").path("open").asInt();
        int mineCount = open.path("filterCounts").path("mine").asInt();
        assertThat(mineCount).isLessThanOrEqualTo(openCount);
        // Same totals whichever chip is selected, and a no-result
        // search must not zero the chips (Tasks totalCounts rule).
        assertThat(mine.path("filterCounts").path("open").asInt())
                .isEqualTo(openCount);
        assertThat(mine.path("filterCounts").path("mine").asInt())
                .isEqualTo(mineCount);
        assertThat(searched.path("total").asInt()).isZero();
        assertThat(searched.path("filterCounts").path("open").asInt())
                .isEqualTo(openCount);
        assertThat(searched.path("filterCounts").path("mine").asInt())
                .isEqualTo(mineCount);
        // The open chip total is the unsearched open list total.
        assertThat(openCount).isEqualTo(open.path("total").asInt());
    }
}
