package com.example.spike.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
import com.example.spike.content.infrastructure.storage.ContentFileStorage;
import com.example.spike.form.infrastructure.persistence.FormFileEntity;
import com.example.spike.form.infrastructure.persistence.FormFileRepository;
import org.flowable.engine.TaskService;

/**
 * Content store foundation: Top/Personal/Work tree, strict allowlist with
 * magic bytes, version chain + revert, rename/move/copy, flat ZIP,
 * metadata + default definitions, tenant isolation, personal/scope
 * permissions, and the form-file / task-document bridges.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class ContentItemApiTest {

    private static final byte[] PDF_V1 =
            "%PDF-1.4\nversion one".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PDF_V2 =
            "%PDF-1.4\nversion two, longer".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PNG = new byte[]{
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
    private static final byte[] EXE = new byte[]{'M', 'Z', (byte) 0x90, 0, 3, 0};

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private FormFileRepository formFileRepository;
    @Autowired
    private ContentFileStorage formFileStorage;
    @Autowired
    private TaskService taskService;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "content-" + System.nanoTime();
    private final String otherTenant = "content-other-" + System.nanoTime();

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
        String groups = "olivia".equals(user)
                ? "access-forms,approvers" : "access-forms";
        return builder.header("X-User", user).header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode json(String body) throws Exception {
        return mapper.readTree(body);
    }

    private JsonNode top(String user) throws Exception {
        String body = mvc.perform(as(get("/api/platform-api/folder-items"), user))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json(body);
    }

    private String personalId(String user) throws Exception {
        return top(user).get("content").get(0).get("id").asString();
    }

    private String workId(String user) throws Exception {
        return top(user).get("content").get(1).get("id").asString();
    }

    private JsonNode createFolder(String user, String parentId, String name)
            throws Exception {
        String body = mvc.perform(as(post("/api/platform-api/folder-items"), user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"parentFolderId\":\""
                                + parentId
                                + "\",\"mimeType\":\"inode/directory\","
                                + "\"type\":\"folder\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json(body);
    }

    private JsonNode upload(String user, String parentId, String name,
                            String mime, byte[] bytes) throws Exception {
        String body = mvc.perform(as(multipart("/api/platform-api/folder-items")
                                .file(new MockMultipartFile("file", name, mime, bytes))
                                .param("name", name)
                                .param("parentFolderId", parentId), user))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json(body);
    }

    private List<String> contentNames(JsonNode folderView) {
        List<String> names = new ArrayList<>();
        folderView.get("content").forEach(item -> names.add(item.get("name").asString()));
        return names;
    }

    @Test
    void treeFoldersUploadAndStrictAllowlist() throws Exception {
        JsonNode top = top("olivia");
        assertThat(top.get("id").asString()).isEqualTo("top");
        assertThat(top.get("name").asString()).isEqualTo("Top");
        assertThat(top.get("readOnly").asBoolean()).isTrue();
        assertThat(top.get("path").get(0).get("name").asString()).isEqualTo("Top");
        assertThat(contentNames(top)).containsExactly("Personal", "Work");
        JsonNode personal = top.get("content").get(0);
        JsonNode work = top.get("content").get(1);
        assertThat(personal.get("scopeType").asString()).isEqualTo("user");
        assertThat(personal.get("scopeId").asString()).isEqualTo("olivia");
        assertThat(personal.get("special").asBoolean()).isTrue();
        assertThat(personal.get("readOnly").asBoolean()).isFalse();
        assertThat(work.get("readOnly").asBoolean()).isTrue();
        assertThat(work.get("permissions").toString())
                .contains("document.view").doesNotContain("document.create");

        String personalId = personal.get("id").asString();
        String workId = work.get("id").asString();
        JsonNode folder = createFolder("olivia", personalId, "Hồ sơ");
        JsonNode sub = createFolder("olivia", folder.get("id").asString(), "Con");
        JsonNode pdf = upload("olivia", sub.get("id").asString(), "a.pdf",
                "application/pdf", PDF_V1);
        assertThat(pdf.get("version").asInt()).isEqualTo(1);
        assertThat(pdf.get("mimeType").asString()).isEqualTo("application/pdf");
        assertThat(pdf.get("simpleType").asString()).isEqualTo("pdf");
        assertThat(pdf.get("scopeType").asString()).isEqualTo("user");
        assertThat(pdf.get("permissions").toString()).contains("document.delete");
        upload("olivia", sub.get("id").asString(), "b.png", "image/png", PNG);
        // Duplicate names are allowed (observed).
        upload("olivia", sub.get("id").asString(), "a.pdf",
                "application/pdf", PDF_V2);

        String subView = mvc.perform(as(get("/api/platform-api/folder-items/"
                        + sub.get("id").asString())
                        .param("showFolders", "true")
                        .param("sort", "name").param("order", "asc"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode subJson = json(subView);
        assertThat(contentNames(subJson)).containsExactly("a.pdf", "a.pdf", "b.png");
        List<String> path = new ArrayList<>();
        subJson.get("path").forEach(e -> path.add(e.get("name").asString()));
        assertThat(path).containsExactly("Top", "Personal", "Hồ sơ", "Con");

        // Flat mode: every file in the subtree, latest version only.
        String flat = mvc.perform(as(get("/api/platform-api/folder-items/" + personalId)
                        .param("showFolders", "false"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(contentNames(json(flat)))
                .containsExactlyInAnyOrder("a.pdf", "a.pdf", "b.png");

        // Upload straight into Work/Top is read-only.
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "a.pdf",
                                "application/pdf", PDF_V1))
                        .param("parentFolderId", workId), "olivia"))
                .andExpect(status().isForbidden());
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "a.pdf",
                                "application/pdf", PDF_V1))
                        .param("parentFolderId", "top"), "olivia"))
                .andExpect(status().isForbidden());

        // Strict allowlist: txt suffix, disguised exe, png-as-pdf, empty.
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "a.txt",
                                "text/plain", "hi".getBytes(StandardCharsets.UTF_8)))
                        .param("parentFolderId", personalId), "olivia"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId").value("fileTypeNotAllowed"));
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "evil.pdf",
                                "application/pdf", EXE))
                        .param("parentFolderId", personalId), "olivia"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId").value("fileTypeNotAllowed"));
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "fake.pdf",
                                "application/pdf", PNG))
                        .param("parentFolderId", personalId), "olivia"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "empty.pdf",
                                "application/pdf", new byte[0]))
                        .param("parentFolderId", personalId), "olivia"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId").value("fileEmpty"));

        // Size cap is the existing config: 10485760 bytes, oversize is 413.
        byte[] big = new byte[10_485_761];
        System.arraycopy(PDF_V1, 0, big, 0, PDF_V1.length);
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "big.pdf",
                                "application/pdf", big))
                        .param("parentFolderId", personalId), "olivia"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.problemId").value("fileTooLarge"));
    }

    @Test
    void versionsRenameMoveCopyZipAndDeleteChain() throws Exception {
        String personalId = personalId("olivia");
        JsonNode folder = createFolder("olivia", personalId, "Docs");
        JsonNode sub = createFolder("olivia", folder.get("id").asString(), "Sub");
        upload("olivia", folder.get("id").asString(), "dup.pdf",
                "application/pdf", PDF_V1);
        upload("olivia", sub.get("id").asString(), "dup.pdf",
                "application/pdf", PDF_V2);

        // Flat ZIP with duplicate-name suffix.
        byte[] zipBytes = mvc.perform(as(get("/api/platform-api/folder-items/"
                        + folder.get("id").asString() + "/data"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("Docs.zip")))
                .andReturn().getResponse().getContentAsByteArray();
        List<String> entries = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(zipBytes))) {
            for (var entry = zip.getNextEntry(); entry != null;
                 entry = zip.getNextEntry()) {
                entries.add(entry.getName());
            }
        }
        assertThat(entries).containsExactlyInAnyOrder("dup.pdf", "dup (2).pdf");

        // Version chain: new-version (fileContent), list, old download, revert.
        JsonNode file = upload("olivia", personalId, "v.pdf",
                "application/pdf", PDF_V1);
        String v1Id = file.get("id").asString();
        String v2Body = mvc.perform(as(multipart(
                                "/api/platform-api/content-items/" + v1Id
                                        + "/new-version")
                                .file(new MockMultipartFile("fileContent", "v.pdf",
                                        "application/pdf", PDF_V2)), "olivia"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode v2 = json(v2Body);
        assertThat(v2.get("version").asInt()).isEqualTo(2);
        assertThat(v2.get("id").asString()).isNotEqualTo(v1Id);
        assertThat(v2.get("versionParentId").asString())
                .isEqualTo(file.get("versionParentId").asString());

        String versionsBody = mvc.perform(as(get(
                        "/api/platform-api/content-items/" + v1Id + "/versions"),
                        "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode versions = json(versionsBody);
        assertThat(versions.size()).isEqualTo(2);
        assertThat(versions.get(0).get("version").asInt()).isEqualTo(2);
        assertThat(versions.get(1).get("version").asInt()).isEqualTo(1);

        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + v1Id + "/data"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PDF_V1))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("inline")));
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + v1Id + "/data/latest"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PDF_V2));

        String v3Body = mvc.perform(as(post("/api/platform-api/content-items/"
                        + v2.get("id").asString() + "/revert/" + v1Id), "olivia"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode v3 = json(v3Body);
        assertThat(v3.get("version").asInt()).isEqualTo(3);
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + v3.get("id").asString() + "/data"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PDF_V1));

        // Rename + move + copy (copy resets version to 1).
        String renamed = mvc.perform(as(put(
                                "/api/content-api/content-service/content-items/"
                                        + v3.get("id").asString()), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"renamed.pdf\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(json(renamed).get("name").asString()).isEqualTo("renamed.pdf");
        assertThat(json(renamed).get("version").asInt()).isEqualTo(3);

        mvc.perform(as(put("/api/content-api/content-service/content-items/"
                                + v3.get("id").asString()), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentFolderId\":\""
                                + folder.get("id").asString() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parentFolderId")
                        .value(folder.get("id").asString()));

        String copyBody = mvc.perform(as(post(
                                "/api/content-api/content-service/content-items/"
                                        + v3.get("id").asString() + "/copy"),
                                "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentFolderId\":\"" + personalId + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode copy = json(copyBody);
        assertThat(copy.get("version").asInt()).isEqualTo(1);
        assertThat(copy.get("id").asString()).isNotEqualTo(v3.get("id").asString());

        // Deleting the latest deletes the whole chain; the copy survives.
        mvc.perform(as(delete("/api/content-api/content-service/content-items/"
                        + v3.get("id").asString()), "olivia"))
                .andExpect(status().isNoContent());
        mvc.perform(as(get("/api/platform-api/content-items/" + v1Id + "/versions"),
                        "olivia"))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + copy.get("id").asString() + "/data"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PDF_V1));

        // Special folders cannot be deleted/renamed.
        mvc.perform(as(delete("/api/content-api/content-service/content-items/"
                        + personalId), "olivia"))
                .andExpect(status().isForbidden());
        mvc.perform(as(put("/api/content-api/content-service/content-items/"
                                + personalId), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Mine\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void metadataAndDefaultDefinitions() throws Exception {
        String definitionsBody = mvc.perform(as(
                        get("/api/platform-api/document-definitions"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode definitions = json(definitionsBody).get("items");
        assertThat(definitions.size()).isEqualTo(3);
        List<String> keys = new ArrayList<>();
        String contractId = null;
        for (JsonNode definition : definitions) {
            keys.add(definition.get("key").asString());
            if ("contract".equals(definition.get("key").asString())) {
                contractId = definition.get("id").asString();
                assertThat(definition.get("name").asString()).isEqualTo("Contract");
            }
        }
        assertThat(keys).containsExactlyInAnyOrder("contract", "general", "policy");

        String personalId = personalId("olivia");
        JsonNode file = upload("olivia", personalId, "contract.pdf",
                "application/pdf", PDF_V1);
        String id = file.get("id").asString();

        mvc.perform(as(put("/api/content-api/content-service/content-items/" + id),
                        "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definitionId\":\"" + contractId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.definitionId").value(contractId))
                .andExpect(jsonPath("$.definitionName").value("Contract"));

        mvc.perform(as(post("/api/platform-api/content-items/" + id + "/metadata"),
                        "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attachments\":[{\"id\":\"" + id
                                + "\",\"metadataProperties\":{\"counterparty\":"
                                + "\"ACME\",\"type\":\"" + contractId + "\"}}]}"))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + id + "/metadata"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counterparty").value("ACME"))
                .andExpect(jsonPath("$.type").value(contractId));

        // Detach the type; unknown definition is 400.
        mvc.perform(as(put("/api/content-api/content-service/content-items/" + id),
                        "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definitionId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.definitionId").value(
                        org.hamcrest.Matchers.nullValue()));
        mvc.perform(as(put("/api/content-api/content-service/content-items/" + id),
                        "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definitionId\":\"no-such\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void personalPermissionsAndTenantIsolation() throws Exception {
        String personalId = personalId("olivia");
        JsonNode file = upload("olivia", personalId, "secret.pdf",
                "application/pdf", PDF_V1);
        String id = file.get("id").asString();

        // Same-tenant stranger: personal tree is owner-only (403).
        mvc.perform(as(get("/api/platform-api/folder-items/" + personalId),
                        "mallory"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + id + "/data"), "mallory"))
                .andExpect(status().isForbidden());
        mvc.perform(as(delete("/api/content-api/content-service/content-items/"
                        + id), "mallory"))
                .andExpect(status().isForbidden());

        // Other tenant: 404 everywhere, including download/ZIP/versions.
        mvc.perform(as(get("/api/content-api/content-service/content-items/" + id),
                        "mallory", otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + id + "/data"), "mallory", otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/platform-api/content-items/" + id + "/versions"),
                        "mallory", otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/platform-api/folder-items/" + personalId),
                        "mallory", otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/platform-api/folder-items/" + personalId + "/data"),
                        "mallory", otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(delete("/api/content-api/content-service/content-items/"
                        + id), "mallory", otherTenant))
                .andExpect(status().isNotFound());

        // Owner still fine after all that.
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + id + "/data"), "olivia"))
                .andExpect(status().isOk());
    }

    @Test
    void formFileBridgeKeepsContractAndCreatorDelete() throws Exception {
        String body = mvc.perform(as(multipart("/api/forms/files")
                                .file(new MockMultipartFile("file", "note.txt",
                                        "text/plain",
                                        "hello".getBytes(StandardCharsets.UTF_8))),
                        "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("note.txt"))
                .andReturn().getResponse().getContentAsString();
        String fileId = json(body).get("fileId").asString();

        // It is a content item in the creator's Personal folder.
        String personalId = personalId("olivia");
        String personalView = mvc.perform(as(
                        get("/api/platform-api/folder-items/" + personalId), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(contentNames(json(personalView))).contains("note.txt");

        // Form list is own-files only (adv-9 privacy); same-tenant
        // stranger download by id (view) still works, but stranger
        // delete is 403 (old hole closed).
        mvc.perform(as(get("/api/forms/files"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.fileId=='" + fileId + "')]")
                        .exists());
        mvc.perform(as(get("/api/forms/files"), "mallory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.fileId=='" + fileId + "')]")
                        .doesNotExist());
        // adv-9: unrelated stranger download reads as 404.
        mvc.perform(as(get("/api/forms/files/" + fileId), "mallory"))
                .andExpect(status().isNotFound());
        mvc.perform(as(delete("/api/forms/files/" + fileId), "mallory"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId").value("fileDeleteForbidden"));
        mvc.perform(as(delete("/api/forms/files/" + fileId), "mallory", otherTenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId").value("fileNotFound"));

        // Legacy adapter still blocks a disguised pdf.
        mvc.perform(as(multipart("/api/forms/files")
                                .file(new MockMultipartFile("file", "evil.pdf",
                                        "application/pdf", EXE)), "olivia"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId").value("fileTypeNotAllowed"));

        // Owner delete works.
        mvc.perform(as(delete("/api/forms/files/" + fileId), "olivia"))
                .andExpect(status().isNoContent());
        mvc.perform(as(get("/api/forms/files/" + fileId), "olivia"))
                .andExpect(status().isNotFound());
    }

    @Test
    void taskDocumentBridgeScopeFolderAndUnrelatedPermissions() throws Exception {
        String startBody = mvc.perform(as(post("/api/work/sample-case/start"),
                        "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String caseId = json(startBody).get("caseInstanceId").asString();
        String tasksBody = mvc.perform(as(get("/api/work/tasks")
                        .param("filter", "open"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String taskId = json(tasksBody).get("items").get(0).get("taskId").asString();

        // Case scope folder auto-creates under Work; unknown scope is 404.
        mvc.perform(as(get("/api/platform-api/folder-items/cmmn/" + caseId),
                        "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value("cmmn"))
                .andExpect(jsonPath("$.special").value(true));
        mvc.perform(as(get("/api/platform-api/folder-items/task/no-such-task"),
                        "olivia"))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/platform-api/folder-items/bpmn/" + caseId),
                        "olivia"))
                .andExpect(status().isNotFound());

        // Claim so olivia is related to the task scope.
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/claim"), "olivia"))
                .andExpect(status().isOk());

        // Task document via the Work API lands in the content store.
        String docBody = mvc.perform(as(post("/api/work/tasks/" + taskId
                                + "/documents"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"a.txt\",\"contentType\":\"text/plain\","
                                + "\"contentBase64\":\"aGk=\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("a.txt"))
                .andExpect(jsonPath("$.content.scopeType").value("task"))
                .andExpect(jsonPath("$.content.taskId").value(taskId))
                .andReturn().getResponse().getContentAsString();
        String docId = json(docBody).get("id").asString();

        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + docId + "')]").exists());
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents/"
                        + docId + "/content"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(content().bytes("hi".getBytes(StandardCharsets.UTF_8)));

        // And it shows in the task scope folder.
        String folderBody = mvc.perform(as(
                        get("/api/platform-api/folder-items/task/" + taskId),
                        "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value("task"))
                .andReturn().getResponse().getContentAsString();
        assertThat(contentNames(json(folderBody))).contains("a.txt");
        String taskFolderId = json(folderBody).get("id").asString();

        // Related user uploads a pdf straight into the task folder.
        JsonNode pdf = upload("olivia", taskFolderId, "task.pdf",
                "application/pdf", PDF_V1);
        assertThat(pdf.get("scopeType").asString()).isEqualTo("task");
        assertThat(pdf.get("taskId").asString()).isEqualTo(taskId);

        // Unrelated same-tenant user: view only, delete/edit/upload 403.
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + pdf.get("id").asString() + "/data"), "mallory"))
                .andExpect(status().isOk());
        mvc.perform(as(delete("/api/content-api/content-service/content-items/"
                        + pdf.get("id").asString()), "mallory"))
                .andExpect(status().isForbidden());
        mvc.perform(as(delete("/api/content-api/content-service/content-items/"
                        + docId), "mallory"))
                .andExpect(status().isForbidden());
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "x.pdf",
                                "application/pdf", PDF_V1))
                        .param("parentFolderId", taskFolderId), "mallory"))
                .andExpect(status().isForbidden());

        // Scoped document definitions: 3 defaults; unknown task 404.
        mvc.perform(as(get("/api/platform-api/tasks/" + taskId
                        + "/document-definitions"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3));
        mvc.perform(as(get("/api/platform-api/case-instances/" + caseId
                        + "/document-definitions"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3));
        mvc.perform(as(get("/api/platform-api/tasks/no-such"
                        + "/document-definitions"), "olivia"))
                .andExpect(status().isNotFound());
    }

    @Test
    void legacyFormFileAndTaskAttachmentMigrateLazily() throws Exception {
        // Seed a pre-content-store form_file row + bytes.
        byte[] legacyBytes = "legacy form".getBytes(StandardCharsets.UTF_8);
        formFileStorage.put("legacy-seed.txt",
                new ByteArrayInputStream(legacyBytes), legacyBytes.length,
                "text/plain");
        formFileRepository.save(new FormFileEntity("legacy-file-1", tenant,
                "legacy.txt", "text/plain", legacyBytes.length,
                "legacy-seed.txt", "olivia", java.time.Instant.now()));

        mvc.perform(as(get("/api/forms/files"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.fileId=='legacy-file-1')]")
                        .exists());
        mvc.perform(as(get("/api/forms/files/legacy-file-1"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(legacyBytes));
        // Same content item id, scope null (migrated, not in Personal).
        mvc.perform(as(get("/api/content-api/content-service/content-items/"
                        + "legacy-file-1"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scopeType").value(
                        org.hamcrest.Matchers.nullValue()));
        mvc.perform(as(delete("/api/forms/files/legacy-file-1"), "mallory"))
                .andExpect(status().isForbidden());
        mvc.perform(as(delete("/api/forms/files/legacy-file-1"), "olivia"))
                .andExpect(status().isNoContent());
        // No resurrection from the legacy row on the next list.
        String listBody = mvc.perform(as(get("/api/forms/files"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(listBody).doesNotContain("legacy-file-1");

        // Seed engine attachments (bytes + URL) on a real task.
        mvc.perform(as(post("/api/work/sample-case/start"), "olivia"))
                .andExpect(status().isOk());
        String tasksBody = mvc.perform(as(get("/api/work/tasks")
                        .param("filter", "open"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String taskId = json(tasksBody).get("items").get(0).get("taskId").asString();
        mvc.perform(as(post("/api/work/tasks/" + taskId + "/claim"), "olivia"))
                .andExpect(status().isOk());
        var attachment = taskService.createAttachment("text/plain", taskId, null,
                "old.txt", "from engine",
                new ByteArrayInputStream("old bytes".getBytes(StandardCharsets.UTF_8)));
        var urlAttachment = taskService.createAttachment("text/plain", taskId, null,
                "link.txt", "url only", "https://example.com/doc");

        String docsBody = mvc.perform(as(get("/api/work/tasks/" + taskId
                        + "/documents"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode docs = json(docsBody).get("items");
        String migratedId = null;
        for (JsonNode doc : docs) {
            if ("old.txt".equals(doc.get("name").asString())) {
                migratedId = doc.get("id").asString();
                assertThat(doc.get("content").get("scopeType").asString())
                        .isEqualTo("task");
            }
        }
        assertThat(migratedId).isNotNull().isNotEqualTo(attachment.getId());

        // Content readable by content id and by legacy attachment id.
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents/"
                        + migratedId + "/content"), "olivia"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(
                        "old bytes".getBytes(StandardCharsets.UTF_8)));
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents/"
                        + attachment.getId() + "/content"), "olivia"))
                .andExpect(status().isOk());

        // URL attachment: listed, but no downloadable bytes (404 problem).
        mvc.perform(as(get("/api/work/tasks/" + taskId + "/documents/"
                        + urlAttachment.getId() + "/content"), "olivia"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.problemId")
                        .value("documentContentNotAvailable"));

        // Deleting the migrated item removes the engine attachment too:
        // the next list does not resurrect it.
        mvc.perform(as(delete("/api/content-api/content-service/content-items/"
                        + migratedId), "olivia"))
                .andExpect(status().isNoContent());
        String afterBody = mvc.perform(as(get("/api/work/tasks/" + taskId
                        + "/documents"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(afterBody).doesNotContain("old.txt").contains("link.txt");
    }
}
