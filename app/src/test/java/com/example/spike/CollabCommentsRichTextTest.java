package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Rich-text comment bodies: {@code bodyHtml} is sanitized server-side
 * against the allowlist, {@code body} stays the plain-text extract
 * for mentions/search/notifications, and plain-text comments keep
 * {@code bodyHtml = null} exactly as before.
 */
@SpringBootTest
class CollabCommentsRichTextTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";

    @Autowired private WebApplicationContext context;
    @Autowired private TaskService taskService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String standaloneTask(String tenantId) {
        Task task = taskService.newTask();
        task.setName("Rich comment scope task");
        task.setTenantId(tenantId);
        taskService.saveTask(task);
        return task.getId();
    }

    @SuppressWarnings("unchecked")
    private <T extends AbstractMockHttpServletRequestBuilder<?>> T as(
            T builder, String user, String tenant) {
        return (T) builder.header(USER, user).header(TENANT, tenant);
    }

    private JsonNode create(String user, String tenant, String json)
            throws Exception {
        MvcResult result = mockMvc.perform(as(post("/api/comments"), user,
                        tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(
                result.getResponse().getContentAsString());
    }

    private String json(String scopeId, String bodyHtml) throws Exception {
        return objectMapper.writeValueAsString(java.util.Map.of(
                "scopeType", "TASK", "scopeId", scopeId,
                "bodyHtml", bodyHtml));
    }

    @Test
    void richBodyIsSanitizedAndBodyIsPlainTextExtract()
            throws Exception {
        String taskId = standaloneTask("default");
        JsonNode comment = create("olivia", "default", json(taskId,
                "<p>Chào <strong>@reviewer</strong></p>"
                        + "<script>alert(1)</script>"
                        + "<p onclick=\"evil()\">xem "
                        + "<a href=\"javascript:alert(2)\">liên kết xấu</a> và "
                        + "<a href=\"https://example.com/@other-tenant-user\">"
                        + "liên kết tốt</a></p>"
                        + "<iframe src=\"https://evil.example\"></iframe>"));
        assertThat(comment.get("bodyHtml").asText()).isEqualTo(
                "<p>Chào <strong>@reviewer</strong></p>"
                        + "<p>xem <a>liên kết xấu</a> và "
                        + "<a href=\"https://example.com/@other-tenant-user\">"
                        + "liên kết tốt</a></p>");
        // Plain extract: no markup, @ in href is not a mention, the
        // @reviewer in text is (and resolves in this tenant).
        assertThat(comment.get("body").asText()).isEqualTo(
                "Chào @reviewer\nxem liên kết xấu và liên kết tốt");
        assertThat(comment.get("mentions").toString())
                .contains("reviewer")
                .doesNotContain("other-tenant-user");

        long id = comment.get("id").asLong();
        mockMvc.perform(as(get("/api/comments/" + id), "reviewer",
                        "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bodyHtml").value(
                        comment.get("bodyHtml").asText()))
                .andExpect(jsonPath("$.body").value(
                        comment.get("body").asText()));
    }

    @Test
    void plainTextCommentKeepsNullBodyHtml() throws Exception {
        String taskId = standaloneTask("default");
        JsonNode comment = create("olivia", "default",
                "{\"scopeType\":\"TASK\",\"scopeId\":\"" + taskId
                        + "\",\"body\":\"<b>không phải HTML</b>\"}");
        assertThat(comment.get("body").asText())
                .isEqualTo("<b>không phải HTML</b>");
        assertThat(comment.get("bodyHtml").isNull()).isTrue();
    }

    @Test
    void emptyOrOversizedRichBodyIsRejected() throws Exception {
        String taskId = standaloneTask("default");
        mockMvc.perform(as(post("/api/comments"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(taskId,
                                "<p></p><script>alert(1)</script>")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("COMMENT_VALIDATION_FAILED"));
        mockMvc.perform(as(post("/api/comments"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(taskId,
                                "<p>" + "x".repeat(4001) + "</p>")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("COMMENT_VALIDATION_FAILED"));
    }

    @Test
    void editSwitchesBetweenRichAndPlainAndHistoryKeepsBoth()
            throws Exception {
        String taskId = standaloneTask("default");
        long id = create("olivia", "default",
                json(taskId, "<p>bản <em>rich</em></p>")).get("id")
                .asLong();

        // Non-author cannot edit rich bodies either.
        mockMvc.perform(as(patch("/api/comments/" + id), "reviewer",
                        "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                java.util.Map.of(
                                        "bodyHtml", "<p>của người khác</p>",
                                        "expectedVersion", 1))))
                .andExpect(status().isForbidden());

        // Plain-text edit clears stored HTML.
        mockMvc.perform(as(patch("/api/comments/" + id), "olivia",
                        "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"bản thuần\","
                                + "\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("bản thuần"))
                .andExpect(jsonPath("$.bodyHtml").value(
                        org.hamcrest.Matchers.nullValue()));

        mockMvc.perform(as(get("/api/comments/" + id + "/history"),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].body")
                        .value("bản rich"))
                .andExpect(jsonPath("$.items[0].bodyHtml")
                        .value("<p>bản <em>rich</em></p>"));
    }

    @Test
    void crossTenantCannotReadOrEditRichComment() throws Exception {
        String taskId = standaloneTask("default");
        long id = create("olivia", "default",
                json(taskId, "<p>nội bộ</p>")).get("id").asLong();

        mockMvc.perform(as(get("/api/comments/" + id), "olivia",
                        "other-tenant"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(patch("/api/comments/" + id), "olivia",
                        "other-tenant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                java.util.Map.of(
                                        "bodyHtml", "<p>chiếm</p>",
                                        "expectedVersion", 1))))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(delete("/api/comments/" + id), "olivia",
                        "other-tenant"))
                .andExpect(status().isNotFound());
    }

    @Test
    void attachmentRelationUnchangedOnRichComment() throws Exception {
        String taskId = standaloneTask("default");
        long id = create("olivia", "default",
                json(taskId, "<p>có <strong>file</strong></p>"))
                .get("id").asLong();
        MockMultipartFile file = new MockMultipartFile("file",
                "bao-cao.txt", "text/plain",
                "nội dung".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(as(multipart(
                        "/api/comments/" + id + "/attachments"),
                        "olivia", "default").file(file))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("bao-cao.txt"));
        mockMvc.perform(as(get("/api/comments/" + id), "reviewer",
                        "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bodyHtml")
                        .value("<p>có <strong>file</strong></p>"))
                .andExpect(jsonPath("$.attachments[0].fileName")
                        .value("bao-cao.txt"));
    }
}
