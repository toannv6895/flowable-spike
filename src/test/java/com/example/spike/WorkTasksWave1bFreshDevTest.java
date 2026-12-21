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
 * Wave-1b fresh dev round (work-tasks): completing a form task via
 * /actions must satisfy the form like the submit endpoint
 * (runtime-1, 422 + task stays open; valid variables complete);
 * Work instances expose completed/all filters + chip counts
 * (ui-7). Tenant is isolated test data, prefix army-work-tasks-.
 */
@SpringBootTest
class WorkTasksWave1bFreshDevTest {
    private static final String TENANT = "army-work-tasks-dev-fresh";
    @Autowired private WebApplicationContext context;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private record Resp(int status, JsonNode body) {
    }

    private Resp call(AbstractMockHttpServletRequestBuilder b,
            String body) throws Exception {
        var request = b.header("X-User", "olivia")
                .header("X-Tenant", TENANT)
                .header("X-Groups", "access-forms,approvers")
                .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.content(body);
        }
        var result = mvc.perform(request).andReturn().getResponse();
        String text = result.getContentAsString();
        return new Resp(result.getStatus(),
                text.isBlank() ? mapper.createObjectNode()
                        : mapper.readTree(text));
    }

    @Test
    void completeFormTaskViaActionsValidatesRequiredFields()
            throws Exception {
        Resp started = call(post("/api/work/sample-case/start"), "{}");
        assertThat(started.status()).isEqualTo(200);
        Resp tasks = call(get("/api/work/tasks?filter=mine&size=50"), null);
        String taskId = null;
        for (JsonNode item : tasks.body().path("items")) {
            if ("loanApplication".equals(item.path("formKey").asText())) {
                taskId = item.path("taskId").asText();
                break;
            }
        }
        assertThat(taskId).isNotBlank();

        Resp invalid = call(post("/api/work/tasks/" + taskId + "/actions"),
                "{\"action\":\"complete\"}");
        assertThat(invalid.status()).isEqualTo(422);

        Resp detail = call(get("/api/work/tasks/" + taskId), null);
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.body().path("task").path("state").asText())
                .isNotEqualTo("completed");

        Resp valid = call(post("/api/work/tasks/" + taskId + "/actions"),
                "{\"action\":\"complete\",\"outcome\":\"approve\","
                        + "\"variables\":{\"applicant\":\"Army Test\","
                        + "\"amount\":1000,\"loanType\":\"personal\","
                        + "\"confirmed\":true}}");
        assertThat(valid.status()).isEqualTo(200);
        assertThat(valid.body().path("completed").asBoolean()).isTrue();
    }

    @Test
    void workInstancesCompletedAndAllFilters() throws Exception {
        call(post("/api/work/sample-case/start"), "{}");
        Resp completed = call(
                get("/api/work/instances?filter=completed&size=20"), null);
        assertThat(completed.status()).isEqualTo(200);
        assertThat(completed.body().path("filterCounts")
                .has("completed")).isTrue();
        assertThat(completed.body().path("filterCounts")
                .has("all")).isTrue();

        Resp all = call(get("/api/work/instances?filter=all&size=20"),
                null);
        assertThat(all.status()).isEqualTo(200);
        JsonNode counts = all.body().path("filterCounts");
        assertThat(counts.path("all").asInt())
                .isEqualTo(counts.path("open").asInt()
                        + counts.path("completed").asInt());
        assertThat(all.body().path("total").asInt())
                .isEqualTo(counts.path("all").asInt());

        Resp bogus = call(
                get("/api/work/instances?filter=bogus&size=20"), null);
        assertThat(bogus.status()).isEqualTo(400);
    }
}
