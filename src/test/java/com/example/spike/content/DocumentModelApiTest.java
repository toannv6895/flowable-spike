package com.example.spike.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * DOC-04 document model authoring: versioned deploy with create/edit
 * metadata forms, Design permission gates, tenant isolation, delete
 * blocked while in use, soft-delete + revive, and the Work
 * document-definitions view carrying forms:{create,edit}.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class DocumentModelApiTest {

    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";
    private static final String READER = "access-forms,access-design";
    private static final String WORK_USER = "access-forms";
    private static final byte[] PDF =
            "%PDF-1.4\ndoc model".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private WebApplicationContext context;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;
    private final String tenant = "docmodel-" + System.nanoTime();
    private final String otherTenant = "docmodel-other-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return as(builder, groups, tenant);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups,
            String tenantId) {
        return builder.header("X-User", "olivia").header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private void deployForm(String key) throws Exception {
        mvc.perform(as(put("/api/forms/" + key), DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"%s","name":{"vi":"Meta","en":"Meta"},
                                 "components":[{"id":"counterparty","type":"text",
                                   "variable":"counterparty","required":true,
                                   "label":{"vi":"Đối tác","en":"Counterparty"}}],
                                 "outcomes":[{"value":"submit","primary":true,
                                   "label":{"vi":"Gửi","en":"Submit"}}]}
                                """.formatted(key)))
                .andExpect(status().isOk());
    }

    private JsonNode deployModel(String key, String body) throws Exception {
        String response = mvc.perform(as(
                        put("/api/platform-api/document-models/" + key), DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }

    @Test
    void deployVersionFormsAndDefinitionsView() throws Exception {
        deployForm("contractMetaCreate");
        deployForm("contractMetaEdit");

        JsonNode v1 = deployModel("loanContract", """
                {"name":"Loan Contract",
                 "forms":{"create":{"key":"contractMetaCreate"},
                          "edit":{"key":"contractMetaEdit"}}}""");
        assertThat(v1.get("version").asInt()).isEqualTo(1);
        assertThat(v1.get("forms").get("create").get("key").asString())
                .isEqualTo("contractMetaCreate");
        assertThat(v1.get("usageCount").asLong()).isZero();

        JsonNode v2 = deployModel("loanContract",
                "{\"name\":\"Loan Contract v2\",\"editFormKey\":\"contractMetaEdit\"}");
        assertThat(v2.get("version").asInt()).isEqualTo(2);
        assertThat(v2.get("id").asString()).isNotEqualTo(v1.get("id").asString());
        assertThat(v2.get("createFormKey").isNull()).isTrue();

        // Work view: defaults + authored model, latest version only.
        String body = mvc.perform(as(get("/api/platform-api/document-definitions"),
                        WORK_USER))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode items = mapper.readTree(body).get("items");
        assertThat(items.size()).isEqualTo(4);
        boolean found = false;
        for (JsonNode item : items) {
            if ("loanContract".equals(item.get("key").asString())) {
                found = true;
                assertThat(item.get("version").asInt()).isEqualTo(2);
                assertThat(item.get("forms").get("edit").get("key").asString())
                        .isEqualTo("contractMetaEdit");
            }
        }
        assertThat(found).isTrue();

        // Unknown metadata form and bad key are rejected.
        mvc.perform(as(put("/api/platform-api/document-models/badForm"), DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"X\",\"editFormKey\":\"noSuchForm\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problemId").value("metadataFormNotFound"));
        mvc.perform(as(put("/api/platform-api/document-models/9bad"), DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"X\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void permissionAndTenantIsolation() throws Exception {
        deployModel("invoice", "{\"name\":\"Invoice\"}");

        // Work user without Design groups: read and write both 403.
        mvc.perform(as(get("/api/platform-api/document-models"), WORK_USER))
                .andExpect(status().isForbidden());
        mvc.perform(as(put("/api/platform-api/document-models/invoice"), WORK_USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Hijack\"}"))
                .andExpect(status().isForbidden());
        // Design reader can read but not write/delete.
        mvc.perform(as(get("/api/platform-api/document-models/invoice"), READER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("invoice"));
        mvc.perform(as(delete("/api/platform-api/document-models/invoice"), READER))
                .andExpect(status().isForbidden());
        // Other tenant sees 404, and its list has only its own defaults.
        mvc.perform(as(get("/api/platform-api/document-models/invoice"),
                        DESIGNER, otherTenant))
                .andExpect(status().isNotFound());
        String body = mvc.perform(as(get("/api/platform-api/document-models"),
                        DESIGNER, otherTenant))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(body).get("items").size()).isEqualTo(3);
    }

    @Test
    void deleteBlockedWhileInUseThenSoftDeleteAndRevive() throws Exception {
        JsonNode model = deployModel("receipt", "{\"name\":\"Receipt\"}");
        String definitionId = model.get("id").asString();

        String top = mvc.perform(as(get("/api/platform-api/folder-items"), DESIGNER))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String personalId = mapper.readTree(top).get("content").get(0)
                .get("id").asString();
        String upload = mvc.perform(as(multipart("/api/platform-api/folder-items")
                                .file(new MockMultipartFile("file", "r.pdf",
                                        "application/pdf", PDF))
                                .param("name", "r.pdf")
                                .param("parentFolderId", personalId), DESIGNER))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String itemId = mapper.readTree(upload).get("id").asString();
        mvc.perform(as(put("/api/content-api/content-service/content-items/" + itemId),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definitionId\":\"" + definitionId + "\"}"))
                .andExpect(status().isOk());

        mvc.perform(as(delete("/api/platform-api/document-models/receipt"), DESIGNER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.problemId").value("definitionInUse"));

        // Detach, then delete works and the model disappears everywhere.
        mvc.perform(as(put("/api/content-api/content-service/content-items/" + itemId),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definitionId\":null}"))
                .andExpect(status().isOk());
        mvc.perform(as(delete("/api/platform-api/document-models/receipt"), DESIGNER))
                .andExpect(status().isNoContent());
        mvc.perform(as(get("/api/platform-api/document-models/receipt"), DESIGNER))
                .andExpect(status().isNotFound());
        // Attaching a deleted definition is rejected.
        mvc.perform(as(put("/api/content-api/content-service/content-items/" + itemId),
                        DESIGNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definitionId\":\"" + definitionId + "\"}"))
                .andExpect(status().isBadRequest());

        // Revive at the next version.
        JsonNode revived = deployModel("receipt", "{\"name\":\"Receipt again\"}");
        assertThat(revived.get("version").asInt()).isEqualTo(2);

        // A deleted default is not re-seeded.
        mvc.perform(as(delete("/api/platform-api/document-models/policy"), DESIGNER))
                .andExpect(status().isNoContent());
        String body = mvc.perform(as(get("/api/platform-api/document-definitions"),
                        WORK_USER))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (JsonNode item : mapper.readTree(body).get("items")) {
            assertThat(item.get("key").asString()).isNotEqualTo("policy");
        }
    }
}
