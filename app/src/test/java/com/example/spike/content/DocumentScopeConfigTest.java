package com.example.spike.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.example.spike.engineshared.application.ModelingDefinitionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Case-model document config [docs]: Documents only on root instance +
 * Folder path for uploaded content items, applied to task document add,
 * scope-folder view/upload and form upload with scope. Defaults off
 * keep previous behaviour (covered by ContentItemApiTest).
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class DocumentScopeConfigTest {

    private static final byte[] PDF =
            "%PDF-1.4\nscope config".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ModelingDefinitionService modelingDefinitions;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "docscope-" + System.nanoTime();
    private final String otherTenant = "docscope-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user) {
        return as(builder, user, tenant);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String tenantId) {
        return builder.header("X-User", user).header("X-Tenant", tenantId)
                .header("X-Groups", "access-forms,approvers");
    }

    private String[] startSampleCaseWithConfig() throws Exception {
        modelingDefinitions.save(tenant, "cmmn", "loanCaseSample",
                "Loan Case Sample",
                mapper.readTree("""
                        {"nodes":[],"edges":[],
                         "caseProps":{"documentsOnlyOnRootInstance":true,
                                      "documentFolderPath":"Hồ sơ/Gốc"}}
                        """),
                null);
        String startBody = mvc.perform(as(post("/api/work/sample-case/start"),
                        "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String caseId = mapper.readTree(startBody).get("caseInstanceId").asString();
        String tasksBody = mvc.perform(as(get("/api/work/tasks")
                        .param("filter", "open"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String taskId = mapper.readTree(tasksBody).get("items").get(0)
                .get("taskId").asString();
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/claim"), "olivia"))
                .andExpect(status().isOk());
        return new String[]{caseId, taskId};
    }

    @Test
    void folderPathAndRootRedirectApplyToTaskDocuments() throws Exception {
        String[] ids = startSampleCaseWithConfig();
        String caseId = ids[0];
        String taskId = ids[1];

        // Task document lands under case scope + folder path, not task.
        String docBody = mvc.perform(as(post("/api/work/tasks/" + taskId
                                + "/documents"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"root.txt\",\"contentType\":\"text/plain\","
                                + "\"contentBase64\":\"aGk=\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.scopeType").value("cmmn"))
                .andExpect(jsonPath("$.content.scopeId").value(caseId))
                .andReturn().getResponse().getContentAsString();
        String docId = mapper.readTree(docBody).get("id").asString();
        String parentFolderId = mapper.readTree(docBody).get("content")
                .get("parentFolderId").asString();

        // Parent chain: Gốc < Hồ sơ < case scope folder.
        JsonNode goc = folder(parentFolderId);
        assertThat(goc.get("name").asString()).isEqualTo("Gốc");
        JsonNode hoSo = folder(goc.get("parentFolderId").asString());
        assertThat(hoSo.get("name").asString()).isEqualTo("Hồ sơ");
        JsonNode caseFolder = folder(hoSo.get("parentFolderId").asString());
        assertThat(caseFolder.get("scopeType").asString()).isEqualTo("cmmn");
        assertThat(caseFolder.get("scopeId").asString()).isEqualTo(caseId);

        // Root documents visible from the task list.
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + docId + "')]").exists());

        // Scope-folder view for the task resolves to the root folder path.
        String viewBody = mvc.perform(as(
                        get("/api/platform-api/folder-items/task/" + taskId),
                        "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode view = mapper.readTree(viewBody);
        assertThat(view.get("name").asString()).isEqualTo("Gốc");
        boolean listed = false;
        for (JsonNode item : view.get("content")) {
            listed |= "root.txt".equals(item.get("name").asString());
        }
        assertThat(listed).isTrue();

        // Form upload with task scope lands in the same folder.
        mvc.perform(as(multipart("/api/forms/files")
                                .file(new MockMultipartFile("file", "form.pdf",
                                        "application/pdf", PDF))
                                .param("taskId", taskId), "olivia"))
                .andExpect(status().isOk());
        String afterBody = mvc.perform(as(
                        get("/api/platform-api/folder-items/task/" + taskId),
                        "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        boolean formListed = false;
        for (JsonNode item : mapper.readTree(afterBody).get("content")) {
            formListed |= "form.pdf".equals(item.get("name").asString());
        }
        assertThat(formListed).isTrue();

        // Other tenant: scope folder 404; unrelated user upload 403.
        mvc.perform(as(get("/api/platform-api/folder-items/task/" + taskId),
                        "olivia", otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                                .file(new MockMultipartFile("file", "x.pdf",
                                        "application/pdf", PDF))
                                .param("parentFolderId", parentFolderId),
                        "mallory"))
                .andExpect(status().isForbidden());
    }

    private JsonNode folder(String folderId) throws Exception {
        String body = mvc.perform(as(
                        get("/api/platform-api/folder-items/" + folderId), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }
}
