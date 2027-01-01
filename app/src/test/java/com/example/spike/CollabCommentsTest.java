package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import com.example.spike.audit.infrastructure.UnifiedAuditRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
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
 * Collaborative comments: TASK/CASE/PROCESS scopes, threads, edit
 * history + expectedVersion, soft delete, mentions + notification
 * queue, attachments, reactions, SSE/poll, and fail-closed tenant
 * isolation on every verb.
 */
@SpringBootTest
class CollabCommentsTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";

    @Autowired private WebApplicationContext context;
    @Autowired private TaskService taskService;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private UnifiedAuditRepository auditRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    // --- fixtures ---------------------------------------------------------

    private String standaloneTask(String tenantId) {
        Task task = taskService.newTask();
        task.setName("Comment scope task");
        task.setTenantId(tenantId);
        taskService.saveTask(task);
        return task.getId();
    }

    private String processInstance() {
        String key = "collabCommentProcess"
                + UUID.randomUUID().toString().replace("-", "");
        repositoryService.createDeployment()
                .addString(key + ".bpmn20.xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                     xmlns:flowable="http://flowable.org/bpmn"
                                     targetNamespace="http://example.com/spike">
                          <process id="%s" isExecutable="true">
                            <startEvent id="start"/>
                            <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                            <userTask id="work" name="Work" flowable:assignee="olivia"/>
                            <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                            <endEvent id="end"/>
                          </process>
                        </definitions>
                        """.formatted(key))
                .deploy();
        return runtimeService.startProcessInstanceByKey(key).getId();
    }

    private String caseInstance() {
        String key = "collabCommentCase"
                + UUID.randomUUID().toString().replace("-", "");
        cmmnRepositoryService.createDeployment()
                .addString(key + ".cmmn", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                                     xmlns:flowable="http://flowable.org/cmmn"
                                     targetNamespace="http://example.com/spike">
                          <case id="%s" name="Comment case">
                            <casePlanModel id="plan" name="Plan">
                              <planItem id="planItemReview" definitionRef="reviewTask"/>
                              <humanTask id="reviewTask" name="Review"
                                         flowable:assignee="olivia"/>
                            </casePlanModel>
                          </case>
                        </definitions>
                        """.formatted(key))
                .deploy();
        return cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(key).start().getId();
    }

    @SuppressWarnings("unchecked")
    private <T extends AbstractMockHttpServletRequestBuilder<?>> T as(
            T builder, String user, String tenant) {
        return (T) builder.header(USER, user).header(TENANT, tenant);
    }

    private JsonNode createComment(String user, String tenant,
                                   String scopeType, String scopeId,
                                   String json) throws Exception {
        MvcResult result = mockMvc.perform(as(post("/api/comments"), user,
                        tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(
                result.getResponse().getContentAsString());
    }

    private JsonNode createOnTask(String user, String taskId, String body)
            throws Exception {
        return createComment(user, "default", "TASK", taskId,
                "{\"scopeType\":\"TASK\",\"scopeId\":\"" + taskId
                        + "\",\"body\":\"" + body + "\"}");
    }

    // --- CRUD on the three scopes -----------------------------------------

    @Test
    void crudOnTaskCaseAndProcessScopes() throws Exception {
        String taskId = standaloneTask("default");
        JsonNode taskComment = createOnTask("olivia", taskId, "Trên task");
        assertThat(taskComment.get("scopeType").asText()).isEqualTo("TASK");
        assertThat(taskComment.get("version").asLong()).isEqualTo(1);
        assertThat(taskComment.get("deleted").asBoolean()).isFalse();

        String caseId = caseInstance();
        JsonNode caseComment = createComment("olivia", "default", "CASE",
                caseId, "{\"scopeType\":\"CASE\",\"scopeId\":\"" + caseId
                        + "\",\"body\":\"Trên hồ sơ\"}");
        assertThat(caseComment.get("scopeType").asText()).isEqualTo("CASE");

        String processId = processInstance();
        JsonNode processComment = createComment("olivia", "default",
                "PROCESS", processId,
                "{\"scopeType\":\"PROCESS\",\"scopeId\":\"" + processId
                        + "\",\"body\":\"Trên quy trình\"}");
        assertThat(processComment.get("scopeType").asText())
                .isEqualTo("PROCESS");

        mockMvc.perform(as(get("/api/comments"), "reviewer", "default")
                        .param("scopeType", "CASE").param("scopeId", caseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].body").value("Trên hồ sơ"));

        // A scope that does not exist in the tenant is a sanitized 404.
        mockMvc.perform(as(post("/api/comments"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"TASK\","
                                + "\"scopeId\":\"no-such-task\","
                                + "\"body\":\"x\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("COMMENT_SCOPE_NOT_FOUND"));
    }

    @Test
    void threadedRepliesValidateParentScope() throws Exception {
        String taskId = standaloneTask("default");
        String otherTaskId = standaloneTask("default");
        JsonNode parent = createOnTask("olivia", taskId, "Gốc");
        long parentId = parent.get("id").asLong();

        JsonNode reply = createComment("reviewer", "default", "TASK",
                taskId, "{\"scopeType\":\"TASK\",\"scopeId\":\"" + taskId
                        + "\",\"parentId\":" + parentId
                        + ",\"body\":\"Trả lời\"}");
        assertThat(reply.get("parentId").asLong()).isEqualTo(parentId);
        assertThat(reply.get("depth").asInt()).isEqualTo(1);

        mockMvc.perform(as(get("/api/comments"), "olivia", "default")
                        .param("scopeType", "TASK").param("scopeId", taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].replyCount").value(1));

        // Parent from another scope is rejected, not silently re-homed.
        mockMvc.perform(as(post("/api/comments"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"TASK\",\"scopeId\":\""
                                + otherTaskId + "\",\"parentId\":"
                                + parentId + ",\"body\":\"Sai scope\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("COMMENT_VALIDATION_FAILED"));
    }

    // --- edit history, version conflict, soft delete ----------------------

    @Test
    void editKeepsHistoryAndRejectsStaleVersion() throws Exception {
        String taskId = standaloneTask("default");
        long id = createOnTask("olivia", taskId, "Bản đầu").get("id")
                .asLong();

        mockMvc.perform(as(patch("/api/comments/" + id), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Bản sửa\","
                                + "\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("Bản sửa"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.edited").value(true));

        // Stale expectedVersion: 409, no silent overwrite.
        mockMvc.perform(as(patch("/api/comments/" + id), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Ghi đè\","
                                + "\"expectedVersion\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("COMMENT_VERSION_CONFLICT"));

        // Another user cannot edit, even with the right version.
        mockMvc.perform(as(patch("/api/comments/" + id), "reviewer",
                        "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Của người khác\","
                                + "\"expectedVersion\":2}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(as(get("/api/comments/" + id + "/history"),
                        "olivia", "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].version").value(1))
                .andExpect(jsonPath("$.items[0].body").value("Bản đầu"))
                .andExpect(jsonPath("$.items[0].editedBy").value("olivia"));

        // History holds replaced bodies: not for other users.
        mockMvc.perform(as(get("/api/comments/" + id + "/history"),
                        "reviewer", "default"))
                .andExpect(status().isForbidden());
    }

    @Test
    void softDeleteLeavesTombstoneAndAdminCanModerate() throws Exception {
        String taskId = standaloneTask("default");
        long id = createOnTask("olivia", taskId, "Sẽ xoá").get("id")
                .asLong();
        createComment("reviewer", "default", "TASK", taskId,
                "{\"scopeType\":\"TASK\",\"scopeId\":\"" + taskId
                        + "\",\"parentId\":" + id
                        + ",\"body\":\"Trả lời còn lại\"}");

        mockMvc.perform(as(delete("/api/comments/" + id), "reviewer",
                        "default"))
                .andExpect(status().isForbidden());

        mockMvc.perform(as(delete("/api/comments/" + id), "olivia",
                        "default").param("expectedVersion", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true))
                .andExpect(jsonPath("$.version").value(2));

        mockMvc.perform(as(get("/api/comments"), "reviewer", "default")
                        .param("scopeType", "TASK").param("scopeId", taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].deleted").value(true))
                .andExpect(jsonPath("$.items[0].body").value(
                        org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.items[1].body")
                        .value("Trả lời còn lại"));

        // Admin-group moderator can delete another user's comment.
        long otherId = createOnTask("reviewer", taskId, "Cần kiểm duyệt")
                .get("id").asLong();
        mockMvc.perform(as(delete("/api/comments/" + otherId), "olivia",
                        "default").header(GROUPS, "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));
    }

    // --- mentions + notification -------------------------------------------

    @Test
    void mentionsNotifyThroughEmailQueueAndRejectCrossTenant()
            throws Exception {
        String taskId = standaloneTask("default");
        JsonNode comment = createComment("olivia", "default", "TASK",
                taskId, "{\"scopeType\":\"TASK\",\"scopeId\":\"" + taskId
                        + "\",\"body\":\"@reviewer xem giúp\","
                        + "\"mentions\":[\"requester\",\"olivia\"]}");
        // Parsed + explicit merged, self-mention dropped.
        assertThat(comment.get("mentions").toString())
                .contains("reviewer").contains("requester")
                .doesNotContain("olivia");

        // Mention emails land in the shared notification queue.
        MvcResult emails = mockMvc.perform(as(
                        get("/api/notifications/emails"), "olivia", "default")
                        .header(GROUPS, "access-hub")
                        .param("limit", "50"))
                .andExpect(status().isOk()).andReturn();
        String queue = emails.getResponse().getContentAsString();
        assertThat(queue).contains("collab-comment")
                .contains("reviewer@example.com");

        // A user of another tenant cannot be mentioned.
        mockMvc.perform(as(post("/api/comments"), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"TASK\",\"scopeId\":\""
                                + taskId + "\",\"body\":\"@other-tenant-user"
                                + " hi\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("COMMENT_MENTION_NOT_IN_TENANT"));
    }

    // --- attachments + reactions -------------------------------------------

    @Test
    void attachmentUploadDownloadAndTypeGate() throws Exception {
        String taskId = standaloneTask("default");
        long id = createOnTask("olivia", taskId, "Có file đính kèm")
                .get("id").asLong();

        MockMultipartFile file = new MockMultipartFile("file",
                "../../etc/bao-cao.txt", "text/plain",
                "nội dung".getBytes(StandardCharsets.UTF_8));
        MvcResult uploaded = mockMvc.perform(as(
                        multipart("/api/comments/" + id + "/attachments"),
                        "olivia", "default").file(file))
                .andExpect(status().isCreated())
                // Path parts stripped: display name only.
                .andExpect(jsonPath("$.fileName").value("bao-cao.txt"))
                .andReturn();
        long attachmentId = objectMapper.readTree(uploaded.getResponse()
                .getContentAsString()).get("id").asLong();

        mockMvc.perform(as(get("/api/comments/" + id + "/attachments/"
                        + attachmentId + "/content"), "reviewer", "default"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options",
                        "nosniff"))
                .andExpect(content().bytes(
                        "nội dung".getBytes(StandardCharsets.UTF_8)));

        // Active content types are refused.
        MockMultipartFile html = new MockMultipartFile("file", "x.html",
                "text/html", "<script>1</script>".getBytes(
                        StandardCharsets.UTF_8));
        mockMvc.perform(as(multipart("/api/comments/" + id
                        + "/attachments"), "olivia", "default").file(html))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("COMMENT_ATTACHMENT_REJECTED"));

        // Only the author attaches; delete removes download access.
        MockMultipartFile other = new MockMultipartFile("file", "a.txt",
                "text/plain", "x".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(as(multipart("/api/comments/" + id
                        + "/attachments"), "reviewer", "default").file(other))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(delete("/api/comments/" + id + "/attachments/"
                        + attachmentId), "olivia", "default"))
                .andExpect(status().isOk());
        mockMvc.perform(as(get("/api/comments/" + id + "/attachments/"
                        + attachmentId + "/content"), "olivia", "default"))
                .andExpect(status().isNotFound());
    }

    @Test
    void reactionToggleAggregatesCounts() throws Exception {
        String taskId = standaloneTask("default");
        long id = createOnTask("olivia", taskId, "Thả cảm xúc").get("id")
                .asLong();

        mockMvc.perform(as(post("/api/comments/" + id + "/reactions"),
                        "reviewer", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emoji\":\"👍\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reacted").value(true))
                .andExpect(jsonPath("$.reactions[0].count").value(1))
                .andExpect(jsonPath("$.reactions[0].reactedByMe")
                        .value(true));

        mockMvc.perform(as(post("/api/comments/" + id + "/reactions"),
                        "requester", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emoji\":\"👍\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reactions[0].count").value(2));

        // Same user again toggles off.
        mockMvc.perform(as(post("/api/comments/" + id + "/reactions"),
                        "reviewer", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emoji\":\"👍\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reacted").value(false))
                .andExpect(jsonPath("$.reactions[0].count").value(1));

        mockMvc.perform(as(post("/api/comments/" + id + "/reactions"),
                        "reviewer", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emoji\":\"💩\"}"))
                .andExpect(status().isBadRequest());
    }

    // --- tenant isolation, fail-closed --------------------------------------

    @Test
    void crossTenantIs404OnEveryVerbAndAnonymousIs401() throws Exception {
        String taskId = standaloneTask("default");
        long id = createOnTask("olivia", taskId, "Chỉ tenant default")
                .get("id").asLong();
        String other = "other";
        String otherUser = "other-tenant-user";

        mockMvc.perform(as(get("/api/comments/" + id), otherUser, other))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/comments"), otherUser, other)
                        .param("scopeType", "TASK").param("scopeId", taskId))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(patch("/api/comments/" + id), otherUser, other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"x\",\"expectedVersion\":1}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(delete("/api/comments/" + id), otherUser, other))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/comments/" + id + "/history"),
                        otherUser, other))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(post("/api/comments/" + id + "/reactions"),
                        otherUser, other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emoji\":\"👍\"}"))
                .andExpect(status().isNotFound());
        MockMultipartFile file = new MockMultipartFile("file", "a.txt",
                "text/plain", "x".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(as(multipart("/api/comments/" + id
                        + "/attachments"), otherUser, other).file(file))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(get("/api/comments/events"), otherUser, other)
                        .param("scopeType", "TASK").param("scopeId", taskId))
                .andExpect(status().isNotFound());

        // No declared user: fail closed, never an anonymous author.
        mockMvc.perform(get("/api/comments")
                        .param("scopeType", "TASK").param("scopeId", taskId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode")
                        .value("COMMENT_UNAUTHENTICATED"));
    }

    // --- realtime: SSE subscribe + poll fallback ----------------------------

    @Test
    void sseSubscribeAndChangesPoll() throws Exception {
        String taskId = standaloneTask("default");
        long id = createOnTask("olivia", taskId, "Thời gian thực")
                .get("id").asLong();

        MvcResult sse = mockMvc.perform(as(get("/api/comments/events"),
                        "reviewer", "default")
                        .param("scopeType", "TASK").param("scopeId", taskId)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        String streamed = sse.getResponse().getContentAsString();
        assertThat(streamed).contains("comment.ready");

        mockMvc.perform(as(get("/api/comments/changes"), "reviewer",
                        "default")
                        .param("scopeType", "TASK").param("scopeId", taskId)
                        .param("since", "2000-01-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.serverTime").isNotEmpty());

        mockMvc.perform(as(get("/api/comments/changes"), "reviewer",
                        "default")
                        .param("scopeType", "TASK").param("scopeId", taskId)
                        .param("since", "2999-01-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    // --- audit trail: exactly one row per effect -------------------------

    /** Comment audit rows of one scope, oldest first. */
    private List<UnifiedAuditEntity> commentAudit(String scopeId) {
        return auditRepository.findAll().stream()
                .filter(row -> scopeId.equals(row.getScopeId())
                        && "comment".equals(row.getAuditType()))
                .sorted(java.util.Comparator.comparing(
                        UnifiedAuditEntity::getId))
                .toList();
    }

    private List<String> auditVerbs(String scopeId) {
        return commentAudit(scopeId).stream()
                .map(UnifiedAuditEntity::getSubType).toList();
    }

    @Test
    void auditTrailExactlyOncePerEffectAndNeverCrossTenant()
            throws Exception {
        String taskId = standaloneTask("default");
        String marker = "noi-dung-nhay-cam-" + UUID.randomUUID();
        long id = createOnTask("olivia", taskId, marker).get("id").asLong();

        // Create: one row, tenant/user/scope/commentId, no raw body.
        List<UnifiedAuditEntity> rows = commentAudit(taskId);
        assertThat(rows).hasSize(1);
        UnifiedAuditEntity created = rows.get(0);
        assertThat(created.getTenantId()).isEqualTo("default");
        assertThat(created.getActor()).isEqualTo("olivia");
        assertThat(created.getCategory()).isEqualTo("BUSINESS");
        assertThat(created.getAction()).isEqualTo("comment.create");
        assertThat(created.getResourceType()).isEqualTo("comment");
        assertThat(created.getResourceId()).isEqualTo(String.valueOf(id));
        assertThat(created.getScopeType()).isEqualTo("task");
        assertThat(created.getSubScopeId()).isEqualTo(taskId);
        assertThat(created.getDetail()).doesNotContain(marker);

        // Edit: exactly one more; a stale edit writes none.
        mockMvc.perform(as(patch("/api/comments/" + id), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Bản sửa " + marker
                                + "\",\"expectedVersion\":1}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(patch("/api/comments/" + id), "olivia", "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Ghi đè\","
                                + "\"expectedVersion\":1}"))
                .andExpect(status().isConflict());
        assertThat(auditVerbs(taskId)).containsExactly("create", "edit");

        // Reaction on/off: one row each, actor is the reactor.
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(as(post("/api/comments/" + id + "/reactions"),
                            "reviewer", "default")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"emoji\":\"👍\"}"))
                    .andExpect(status().isOk());
        }
        assertThat(auditVerbs(taskId)).containsExactly("create", "edit",
                "reaction-add", "reaction-remove");
        assertThat(commentAudit(taskId).get(2).getActor())
                .isEqualTo("reviewer");

        // Attachment add/delete: one row each, no file content.
        MockMultipartFile file = new MockMultipartFile("file", "bao-cao.txt",
                "text/plain", marker.getBytes(StandardCharsets.UTF_8));
        MvcResult uploaded = mockMvc.perform(as(
                        multipart("/api/comments/" + id + "/attachments"),
                        "olivia", "default").file(file))
                .andExpect(status().isCreated()).andReturn();
        long attachmentId = objectMapper.readTree(uploaded.getResponse()
                .getContentAsString()).get("id").asLong();
        mockMvc.perform(as(delete("/api/comments/" + id + "/attachments/"
                        + attachmentId), "olivia", "default"))
                .andExpect(status().isOk());
        // Repeat delete of the same attachment: 404, no second row.
        mockMvc.perform(as(delete("/api/comments/" + id + "/attachments/"
                        + attachmentId), "olivia", "default"))
                .andExpect(status().isNotFound());
        assertThat(auditVerbs(taskId)).containsExactly("create", "edit",
                "reaction-add", "reaction-remove", "attachment-add",
                "attachment-delete");

        // Cross-tenant verbs are 404 and write no audit row at all.
        String other = "other";
        String otherUser = "other-tenant-user";
        mockMvc.perform(as(post("/api/comments"), otherUser, other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"TASK\",\"scopeId\":\""
                                + taskId + "\",\"body\":\"x\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(patch("/api/comments/" + id), otherUser, other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"x\",\"expectedVersion\":2}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(delete("/api/comments/" + id), otherUser, other))
                .andExpect(status().isNotFound());
        mockMvc.perform(as(post("/api/comments/" + id + "/reactions"),
                        otherUser, other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emoji\":\"👍\"}"))
                .andExpect(status().isNotFound());
        MockMultipartFile otherFile = new MockMultipartFile("file", "a.txt",
                "text/plain", "x".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(as(multipart("/api/comments/" + id
                        + "/attachments"), otherUser, other).file(otherFile))
                .andExpect(status().isNotFound());
        assertThat(commentAudit(taskId)).hasSize(6);
        assertThat(commentAudit(taskId))
                .allSatisfy(row -> assertThat(row.getTenantId())
                        .isEqualTo("default"));

        // Delete: one row; the idempotent repeat writes none. The
        // body marker never reached any audit detail.
        mockMvc.perform(as(delete("/api/comments/" + id), "olivia",
                        "default").param("expectedVersion", "2"))
                .andExpect(status().isOk());
        mockMvc.perform(as(delete("/api/comments/" + id), "olivia",
                        "default"))
                .andExpect(status().isOk());
        assertThat(auditVerbs(taskId)).containsExactly("create", "edit",
                "reaction-add", "reaction-remove", "attachment-add",
                "attachment-delete", "delete");
        assertThat(commentAudit(taskId)).allSatisfy(row ->
                assertThat(row.getDetail() == null ? "" : row.getDetail())
                        .doesNotContain(marker));
    }

    @Test
    void auditScopeMapsCaseToCmmnAndProcessToBpmn() throws Exception {
        String caseId = caseInstance();
        createComment("olivia", "default", "CASE", caseId,
                "{\"scopeType\":\"CASE\",\"scopeId\":\"" + caseId
                        + "\",\"body\":\"Trên hồ sơ\"}");
        assertThat(commentAudit(caseId)).hasSize(1);
        assertThat(commentAudit(caseId).get(0).getScopeType())
                .isEqualTo("cmmn");
        assertThat(commentAudit(caseId).get(0).getSubScopeId()).isNull();

        String processId = processInstance();
        createComment("olivia", "default", "PROCESS", processId,
                "{\"scopeType\":\"PROCESS\",\"scopeId\":\"" + processId
                        + "\",\"body\":\"Trên quy trình\"}");
        assertThat(commentAudit(processId)).hasSize(1);
        assertThat(commentAudit(processId).get(0).getScopeType())
                .isEqualTo("bpmn");
    }

    // --- list paging: total/limit/offset ----------------------------------

    @Test
    void listPagingHonoursTotalLimitOffset() throws Exception {
        String taskId = standaloneTask("default");
        java.util.List<Long> ids = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(createOnTask("olivia", taskId, "Bình luận " + i)
                    .get("id").asLong());
        }
        // Pages are disjoint, oldest first, total always the full count.
        for (int offset = 0; offset < 5; offset += 2) {
            MvcResult page = mockMvc.perform(as(get("/api/comments"),
                            "olivia", "default")
                            .param("scopeType", "TASK")
                            .param("scopeId", taskId)
                            .param("limit", "2")
                            .param("offset", String.valueOf(offset)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(5))
                    .andReturn();
            JsonNode items = objectMapper.readTree(page.getResponse()
                    .getContentAsString()).get("items");
            assertThat(items).hasSize(Math.min(2, 5 - offset));
            assertThat(items.get(0).get("id").asLong())
                    .isEqualTo(ids.get(offset));
        }
        // Offset past the end (even absurdly large) is an empty page
        // with the real total, never an error or a silent full list.
        mockMvc.perform(as(get("/api/comments"), "olivia", "default")
                        .param("scopeType", "TASK").param("scopeId", taskId)
                        .param("limit", "2").param("offset", "999999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.items").isEmpty());
    }
}
