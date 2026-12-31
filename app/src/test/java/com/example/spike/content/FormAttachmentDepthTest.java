package com.example.spike.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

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
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * DOC-06 form attachment depth: schema validation, server-side submit
 * validation (required/min/max/extension/size/fileId existence/tenant/
 * access/content model), multi-file variable shape, upload with
 * content type + metadata, delete policies, and the gallery query.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-attachment-files")
class FormAttachmentDepthTest {

    private static final byte[] PDF =
            "%PDF-1.4\nattachment".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PNG = new byte[]{
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
    private static final byte[] TXT =
            "plain text".getBytes(StandardCharsets.UTF_8);

    private static final String ATTACH_FORM = """
            {"key":"attachForm","name":"Attach","components":[
              {"id":"docs","type":"file","variable":"docs",
               "label":{"vi":"Hồ sơ","en":"Documents"},
               "multiple":true,"minFiles":2,"maxFiles":3,
               "validExtensions":["pdf","png"],"maxSize":1000,
               "previewType":"gallery","autoupload":false,
               "allowDelete":"newOnly","hasContentModel":true,
               "requireContentModel":true,
               "allowedContentModels":["contract","general"]},
              {"id":"idCard","type":"file","variable":"idCard","required":true,
               "label":{"vi":"CCCD","en":"ID card"},
               "validExtensions":[".pdf"],"previewType":"thumbnail",
               "allowDelete":"all"},
              {"id":"gal","type":"documentGallery","fileIds":[],
               "previewType":"gallery","openDocument":true,
               "contentQuery":{"definitionKeys":["contract"]}}],
             "outcomes":[{"value":"save","primary":true}]}
            """;

    @Autowired
    private WebApplicationContext context;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "attach-" + System.nanoTime();
    private final String otherTenant = "attach-other-" + System.nanoTime();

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
                .header("X-Groups", "access-forms,access-modeling-write");
    }

    private void deploy(String formJson) throws Exception {
        mvc.perform(as(post("/api/forms"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formJson))
                .andExpect(status().isOk());
    }

    private JsonNode upload(String user, String name, String mime, byte[] bytes,
                            String... params) throws Exception {
        return upload(user, tenant, name, mime, bytes, params);
    }

    private JsonNode upload(String user, String tenantId, String name,
                            String mime, byte[] bytes,
                            String... params) throws Exception {
        MockMultipartHttpServletRequestBuilder builder =
                multipart("/api/forms/files")
                        .file(new MockMultipartFile("file", name, mime, bytes));
        for (int i = 0; i + 1 < params.length; i += 2) {
            builder.param(params[i], params[i + 1]);
        }
        String body = mvc.perform(as(builder, user, tenantId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    private String uploadId(String user, String name, String mime, byte[] bytes,
                            String... params) throws Exception {
        return upload(user, name, mime, bytes, params).get("fileId").asString();
    }

    private String typedPdf(String name, String definitionKey) throws Exception {
        return uploadId("olivia", name, "application/pdf", PDF,
                "definitionKey", definitionKey);
    }

    private void submitExpectProblem(String formKey, String variables,
                                     String problemId, String variable)
            throws Exception {
        mvc.perform(as(post("/api/forms/" + formKey + "/submit"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":"
                                + variables + "}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problems[?(@.problemId=='" + problemId
                        + "' && @.variable=='" + variable + "')]")
                        .isNotEmpty());
    }

    @Test
    void attachmentSchemaValidation() throws Exception {
        mvc.perform(as(post("/api/forms/attachForm/validate"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ATTACH_FORM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));

        String[] badComponents = {
                // minFiles above maxFiles
                "{\"id\":\"f\",\"type\":\"file\",\"variable\":\"f\","
                        + "\"multiple\":true,\"minFiles\":3,\"maxFiles\":2}",
                // maxFiles above 1 without multiple
                "{\"id\":\"f\",\"type\":\"file\",\"variable\":\"f\","
                        + "\"maxFiles\":2}",
                // unknown preview type
                "{\"id\":\"f\",\"type\":\"file\",\"variable\":\"f\","
                        + "\"previewType\":\"huge\"}",
                // unknown delete policy
                "{\"id\":\"f\",\"type\":\"file\",\"variable\":\"f\","
                        + "\"allowDelete\":\"sometimes\"}",
                // malformed extension
                "{\"id\":\"f\",\"type\":\"file\",\"variable\":\"f\","
                        + "\"validExtensions\":[\"tar.gz\"]}",
                // gallery query scope type
                "{\"id\":\"g\",\"type\":\"documentGallery\","
                        + "\"contentQuery\":{\"scopeType\":\"planet\"}}",
        };
        for (String component : badComponents) {
            String form = "{\"key\":\"badAttach\",\"name\":\"x\",\"components\":["
                    + component
                    + "],\"outcomes\":[{\"value\":\"save\",\"primary\":true}]}";
            mvc.perform(as(post("/api/forms/badAttach/validate"), "olivia")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(form))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.validationStatus").value("error"))
                    .andExpect(jsonPath(
                            "$.validations[?(@.problemId=='invalidAttachment')]")
                            .isNotEmpty());
        }
    }

    @Test
    void submitValidationEnforcesAttachmentRules() throws Exception {
        deploy(ATTACH_FORM);
        String idCard = uploadId("olivia", "id.pdf", "application/pdf", PDF);
        String doc1 = typedPdf("a.pdf", "contract");
        String doc2 = uploadId("olivia", "b.png", "image/png", PNG,
                "definitionKey", "general");

        // Missing required single + below minFiles on the multi field.
        submitExpectProblem("attachForm", "{}", "required", "idCard");
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\"}",
                "attachmentTooFew", "docs");
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\",\"docs\":[\"" + doc1 + "\"]}",
                "attachmentTooFew", "docs");

        // Above maxFiles.
        String doc3 = typedPdf("c.pdf", "contract");
        String doc4 = typedPdf("d.pdf", "general");
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\",\"docs\":[\"" + doc1 + "\",\""
                        + doc2 + "\",\"" + doc3 + "\",\"" + doc4 + "\"]}",
                "attachmentTooMany", "docs");

        // Wrong extension against the stored file.
        String txt = uploadId("olivia", "note.txt", "text/plain", TXT,
                "definitionKey", "contract");
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\",\"docs\":[\"" + doc1 + "\",\""
                        + txt + "\"]}",
                "attachmentExtensionNotAllowed", "docs");

        // Stored file over the field maxSize.
        byte[] big = new byte[1500];
        System.arraycopy(PDF, 0, big, 0, PDF.length);
        String bigId = uploadId("olivia", "big.pdf", "application/pdf", big,
                "definitionKey", "contract");
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\",\"docs\":[\"" + doc1 + "\",\""
                        + bigId + "\"]}",
                "attachmentFileTooLarge", "docs");

        // Made-up fileId and another tenant's fileId do not resolve.
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard
                        + "\",\"docs\":[\"" + doc1 + "\",\"no-such-file\"]}",
                "attachmentFileNotFound", "docs");
        String foreign = upload("olivia", otherTenant, "foreign.pdf",
                "application/pdf", PDF).get("fileId").asString();
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\",\"docs\":[\"" + doc1 + "\",\""
                        + foreign + "\"]}",
                "attachmentFileNotFound", "docs");

        // Another user's unsubmitted file cannot be referenced.
        String mallorys = uploadId("mallory", "mallory.pdf",
                "application/pdf", PDF, "definitionKey", "contract");
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\",\"docs\":[\"" + doc1 + "\",\""
                        + mallorys + "\"]}",
                "attachmentFileNotAccessible", "docs");

        // requireContentModel: untyped file rejected.
        String untyped = uploadId("olivia", "untyped.pdf",
                "application/pdf", PDF);
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\",\"docs\":[\"" + doc1 + "\",\""
                        + untyped + "\"]}",
                "attachmentContentModelRequired", "docs");

        // allowedContentModels: policy is outside contract/general.
        String policy = typedPdf("policy.pdf", "policy");
        submitExpectProblem("attachForm",
                "{\"idCard\":\"" + idCard + "\",\"docs\":[\"" + doc1 + "\",\""
                        + policy + "\"]}",
                "attachmentContentModelNotAllowed", "docs");

        // Happy path: multi binds an array of server-built references,
        // the single field keeps its legacy bare-string shape.
        String body = mvc.perform(as(post("/api/forms/attachForm/submit"),
                        "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{"
                                + "\"idCard\":\"" + idCard + "\","
                                + "\"docs\":[{\"fileId\":\"" + doc1
                                + "\",\"name\":\"forged.exe\",\"size\":1},\""
                                + doc2 + "\"]}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.idCard").value(idCard))
                .andExpect(jsonPath("$.variables.docs[0].fileId").value(doc1))
                .andExpect(jsonPath("$.variables.docs[0].name").value("a.pdf"))
                .andExpect(jsonPath("$.variables.docs[0].definitionKey")
                        .value("contract"))
                .andExpect(jsonPath("$.variables.docs[1].fileId").value(doc2))
                .andExpect(jsonPath("$.variables.docs[1].definitionKey")
                        .value("general"))
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(body).get("variables").get("docs"))
                .hasSize(2);
    }

    @Test
    void uploadWithMetadataContextAndGalleryQuery() throws Exception {
        deploy(ATTACH_FORM);

        JsonNode stored = upload("olivia", "contract-zz.pdf",
                "application/pdf", PDF,
                "definitionKey", "contract",
                "metadataProperties", "{\"counterparty\":\"ACME\"}");
        assertThat(stored.get("definitionKey").asString()).isEqualTo("contract");
        assertThat(stored.get("definitionId").asString()).isNotBlank();
        assertThat(stored.get("metadataProperties").get("counterparty")
                .asString()).isEqualTo("ACME");
        assertThat(stored.get("metadataProperties").get("type").asString())
                .isEqualTo(stored.get("definitionId").asString());
        assertThat(stored.get("scopeType").asString()).isEqualTo("user");

        // Unknown definition key / id reject before storing.
        mvc.perform(as(multipart("/api/forms/files")
                        .file(new MockMultipartFile("file", "x.pdf",
                                "application/pdf", PDF))
                        .param("definitionKey", "no-such-model"), "olivia"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId")
                        .value("definitionNotFound"));

        // Field context enforces extension/size/allowed models at upload.
        mvc.perform(as(multipart("/api/forms/files")
                        .file(new MockMultipartFile("file", "x.txt",
                                "text/plain", TXT))
                        .param("formKey", "attachForm")
                        .param("componentId", "docs"), "olivia"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problemId")
                        .value("attachmentExtensionNotAllowed"));
        mvc.perform(as(multipart("/api/forms/files")
                        .file(new MockMultipartFile("file", "x.pdf",
                                "application/pdf", PDF))
                        .param("definitionKey", "policy")
                        .param("formKey", "attachForm")
                        .param("componentId", "docs"), "olivia"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.problemId")
                        .value("attachmentContentModelNotAllowed"));

        // Gallery query by definition key + name, with definitionKey out.
        String gallery = mvc.perform(as(get("/api/forms/gallery")
                        .param("definitionKeys", "contract")
                        .param("nameLike", "contract-zz"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode items = mapper.readTree(gallery).get("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("definitionKey").asString())
                .isEqualTo("contract");
        assertThat(items.get(0).get("downloadUrl").asString())
                .contains("/data/latest");

        // Another user's Personal library file stays out of the gallery.
        String top = mvc.perform(as(get("/api/platform-api/folder-items"),
                        "mallory"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String personalId = mapper.readTree(top).get("content").get(0)
                .get("id").asString();
        mvc.perform(as(multipart("/api/platform-api/folder-items")
                        .file(new MockMultipartFile("file", "secret-zz.pdf",
                                "application/pdf", PDF))
                        .param("parentFolderId", personalId)
                        .param("name", "secret-zz.pdf"), "mallory"))
                .andExpect(status().isCreated());
        String secretGallery = mvc.perform(as(get("/api/forms/gallery")
                        .param("nameLike", "secret-zz"), "olivia"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(secretGallery).get("items")).isEmpty();
    }

    @Test
    void deletePoliciesEnforcedServerSide() throws Exception {
        deploy("""
                {"key":"deleteForm","name":"Delete","components":[
                  {"id":"keep","type":"file","variable":"keep",
                   "allowDelete":"none"},
                  {"id":"any","type":"file","variable":"any",
                   "allowDelete":"all"},
                  {"id":"fresh","type":"file","variable":"fresh",
                   "allowDelete":"newOnly"}],
                 "outcomes":[{"value":"save","primary":true}]}
                """);
        String keep = uploadId("olivia", "keep.pdf", "application/pdf", PDF);
        String any = uploadId("olivia", "any.pdf", "application/pdf", PDF);
        String fresh = uploadId("olivia", "fresh.pdf", "application/pdf", PDF);
        mvc.perform(as(post("/api/forms/deleteForm/submit"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{"
                                + "\"keep\":\"" + keep + "\",\"any\":\"" + any
                                + "\",\"fresh\":\"" + fresh + "\"}}"))
                .andExpect(status().isOk());

        // none: even the creator cannot delete after submit.
        mvc.perform(as(delete("/api/forms/files/" + keep)
                        .param("formKey", "deleteForm")
                        .param("componentId", "keep"), "olivia"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.problemId")
                        .value("fileDeleteForbidden"));
        // newOnly: submitted file is no longer new.
        mvc.perform(as(delete("/api/forms/files/" + fresh)
                        .param("formKey", "deleteForm")
                        .param("componentId", "fresh"), "olivia"))
                .andExpect(status().isForbidden());
        // Default without field context is newOnly too.
        mvc.perform(as(delete("/api/forms/files/" + fresh), "olivia"))
                .andExpect(status().isForbidden());
        // all: creator may delete a submitted file.
        mvc.perform(as(delete("/api/forms/files/" + any)
                        .param("formKey", "deleteForm")
                        .param("componentId", "any"), "olivia"))
                .andExpect(status().isNoContent());
        // newOnly: a fresh, unsubmitted upload deletes fine.
        String fresh2 = uploadId("olivia", "fresh2.pdf",
                "application/pdf", PDF);
        mvc.perform(as(delete("/api/forms/files/" + fresh2)
                        .param("formKey", "deleteForm")
                        .param("componentId", "fresh"), "olivia"))
                .andExpect(status().isNoContent());
        // Non-creator and other tenant keep their 403/404.
        String mine = uploadId("olivia", "mine.pdf", "application/pdf", PDF);
        mvc.perform(as(delete("/api/forms/files/" + mine), "mallory"))
                .andExpect(status().isForbidden());
        mvc.perform(as(delete("/api/forms/files/" + mine), "olivia",
                        otherTenant))
                .andExpect(status().isNotFound());
    }

    @Test
    void legacySingleFileFormKeepsWorking() throws Exception {
        deploy("""
                {"key":"legacyForm","name":"Legacy","components":[
                  {"id":"doc","type":"file","variable":"document",
                   "label":{"vi":"Tài liệu","en":"Document"},
                   "accept":".pdf","maxSize":5000000,"required":true}],
                 "outcomes":[{"value":"save","primary":true}]}
                """);
        String pdf = uploadId("olivia", "legacy.pdf", "application/pdf", PDF);
        // Legacy metadata-object shape is kept, fields refreshed.
        mvc.perform(as(post("/api/forms/legacyForm/submit"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{"
                                + "\"document\":{\"fileId\":\"" + pdf
                                + "\",\"name\":\"legacy.pdf\",\"size\":999,"
                                + "\"contentType\":\"application/pdf\","
                                + "\"value\":\"" + pdf + "\"}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.document.fileId").value(pdf))
                .andExpect(jsonPath("$.variables.document.size")
                        .value(PDF.length));
        // Legacy accept now enforces server-side too.
        String txt = uploadId("olivia", "legacy.txt", "text/plain", TXT);
        submitExpectProblem("legacyForm",
                "{\"document\":\"" + txt + "\"}",
                "attachmentExtensionNotAllowed", "document");
        // A single field still rejects two files by default.
        String pdf2 = uploadId("olivia", "legacy2.pdf",
                "application/pdf", PDF);
        submitExpectProblem("legacyForm",
                "{\"document\":[\"" + pdf + "\",\"" + pdf2 + "\"]}",
                "attachmentTooMany", "document");
    }

    @Test
    void fileFieldInsideSubformRowsValidated() throws Exception {
        deploy("""
                {"key":"subAttachForm","name":"Sub","components":[
                  {"id":"rows","type":"subform","variable":"rows",
                   "repeat":true,"components":[
                     {"id":"doc","type":"file","variable":"doc",
                      "required":true,"validExtensions":["pdf"]}]}],
                 "outcomes":[{"value":"save","primary":true}]}
                """);
        submitExpectProblem("subAttachForm",
                "{\"rows\":[{\"doc\":\"no-such-file\"}]}",
                "attachmentFileNotFound", "rows[0].doc");
        String pdf = uploadId("olivia", "row.pdf", "application/pdf", PDF);
        mvc.perform(as(post("/api/forms/subAttachForm/submit"), "olivia")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"save\",\"variables\":{"
                                + "\"rows\":[{\"doc\":\"" + pdf + "\"}]}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.rows[0].doc").value(pdf));
    }
}
