package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Gate B (Toan 20:35 VN 31/12/2026): unconfigured elements save as
 * draft, publish is blocked with structured element/field errors,
 * configured definitions publish, and a draft never leaks into the
 * published/runtime read. Seeded with the 16 gate-failing types.
 */
@SpringBootTest
class PageFormGateBDraftPublishTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String ACCESS = "access-forms,access-modeling-write";

    /** type -> fields a publish blocker may name for the missing config. */
    private static final Map<String, List<String>> UNCONFIGURED = Map.ofEntries(
            Map.entry("queryTable", List.of("query", "definitionKey", "datasource")),
            Map.entry("gridData", List.of("query", "gridData", "definitionKey", "datasource")),
            Map.entry("dataObjectTable", List.of("datasource", "definitionKey")),
            Map.entry("pdfViewer", List.of("src")),
            Map.entry("iframe", List.of("src")),
            Map.entry("image", List.of("src", "srcs")),
            Map.entry("dataObjectSelect", List.of("datasource", "definitionKey")),
            Map.entry("serviceModelSelect", List.of("datasource", "serviceKey")),
            Map.entry("serviceModelTable", List.of("datasource", "serviceKey")),
            Map.entry("createInstanceButton", List.of("definitionKey")),
            Map.entry("serviceButton", List.of("serviceKey", "operationKey", "action")),
            Map.entry("work-action", List.of("actionKey", "action")),
            Map.entry("record", List.of("typeKey", "recordBinding", "datasource", "definitionKey")),
            Map.entry("kanban", List.of("typeKey", "kanban", "datasource")),
            Map.entry("calendar", List.of("typeKey", "calendar", "datasource")),
            Map.entry("userEventListenerButton", List.of("planItemDefinitionId")));

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String component(String type) {
        String variable = type.endsWith("Select")
                ? ",\"variable\":\"picked\"" : "";
        return "{\"id\":\"el1\",\"type\":\"" + type
                + "\",\"label\":\"Element\"" + variable + "}";
    }

    private String formDef(String key, String componentJson) {
        return "{\"key\":\"" + key + "\",\"name\":\"Gate B " + key
                + "\",\"status\":\"DRAFT\",\"components\":["
                + componentJson + "],\"outcomes\":[{\"value\":\"submit\"}]}";
    }

    private String pageDef(String key, String componentJson) {
        return "{\"key\":\"" + key + "\",\"name\":\"Gate B " + key
                + "\",\"modelType\":\"page\",\"schemaVersion\":2,"
                + "\"status\":\"DRAFT\",\"components\":["
                + componentJson + "],\"outcomes\":[]}";
    }

    private JsonNode body(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    private void assertStructuredBlocker(JsonNode payload, String type) {
        JsonNode validations = payload.path("validations");
        assertThat(validations.isArray()).as("validations array").isTrue();
        boolean found = false;
        for (JsonNode problem : validations) {
            if ("el1".equals(problem.path("elementId").asString(null))
                    && type.equals(problem.path("elementType").asString(null))
                    && UNCONFIGURED.get(type).contains(
                            problem.path("field").asString(null))) {
                assertThat(problem.path("code").asString(null)).isNotBlank();
                assertThat(problem.path("path").asString(null))
                        .startsWith("components[0]");
                assertThat(problem.path("message").asString(null)).isNotBlank();
                assertThat(problem.path("suggestion").asString(null))
                        .isNotBlank();
                found = true;
            }
        }
        assertThat(found).as("structured blocker for %s in %s", type,
                validations).isTrue();
    }

    @Test
    void sixteenUnconfiguredTypesSaveDraftButPublishBlockedForm()
            throws Exception {
        String tenant = "gateb-form16";
        for (String type : UNCONFIGURED.keySet()) {
            String key = "gateB" + type.replace("-", "");
            MvcResult draft = mockMvc.perform(put("/api/forms/" + key)
                            .header(USER, "u1").header(TENANT, tenant)
                            .header(GROUPS, ACCESS)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(formDef(key, component(type))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("DRAFT"))
                    .andExpect(jsonPath("$.hasDraft").value(true))
                    .andReturn();
            assertThat(body(draft).path("publishable").asBoolean())
                    .as("publishable for unconfigured %s: %s", type,
                            body(draft).path("validations"))
                    .isFalse();
            assertStructuredBlocker(body(draft), type);

            // Designer/preview read sees the draft...
            mockMvc.perform(get("/api/forms/" + key).param("draft", "true")
                            .header(USER, "u1").header(TENANT, tenant)
                            .header(GROUPS, ACCESS))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("DRAFT"))
                    .andExpect(jsonPath("$.components[0].type").value(type));
            // ...the published/runtime read does not.
            mockMvc.perform(get("/api/forms/" + key)
                            .header(USER, "u1").header(TENANT, tenant)
                            .header(GROUPS, ACCESS))
                    .andExpect(status().isNotFound());

            MvcResult publish = mockMvc.perform(
                            post("/api/forms/" + key + "/publish")
                                    .header(USER, "u1").header(TENANT, tenant)
                                    .header(GROUPS, ACCESS))
                    .andExpect(status().isBadRequest())
                    .andReturn();
            assertStructuredBlocker(body(publish), type);
        }
    }

    @Test
    void unconfiguredTypesSaveDraftButPublishBlockedPage()
            throws Exception {
        String tenant = "gateb-page15";
        for (String type : UNCONFIGURED.keySet()) {
            if ("userEventListenerButton".equals(type)) {
                continue; // not on the page palette
            }
            String key = "gateBPage" + type.replace("-", "");
            MvcResult draft = mockMvc.perform(put("/api/pages/" + key)
                            .header(USER, "u1").header(TENANT, tenant)
                            .header(GROUPS, ACCESS)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(pageDef(key, component(type))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("DRAFT"))
                    .andReturn();
            assertThat(body(draft).path("publishable").asBoolean())
                    .as("page publishable for unconfigured %s: %s", type,
                            body(draft).path("validations"))
                    .isFalse();
            assertStructuredBlocker(body(draft), type);
            mockMvc.perform(get("/api/pages/" + key)
                            .header(USER, "u1").header(TENANT, tenant)
                            .header(GROUPS, ACCESS))
                    .andExpect(status().isNotFound());
            MvcResult publish = mockMvc.perform(
                            post("/api/pages/" + key + "/publish")
                                    .header(USER, "u1").header(TENANT, tenant)
                                    .header(GROUPS, ACCESS))
                    .andExpect(status().isBadRequest())
                    .andReturn();
            assertStructuredBlocker(body(publish), type);
        }
    }

    @Test
    void configuredDraftPublishesAndDraftClears() throws Exception {
        String tenant = "gateb-configured";
        String key = "gateBConfigured";
        mockMvc.perform(put("/api/forms/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formDef(key,
                                "{\"id\":\"el1\",\"type\":\"image\","
                                        + "\"label\":\"Img\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishable").value(false));
        mockMvc.perform(post("/api/forms/" + key + "/publish")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isBadRequest());
        // Configure, save draft again, publish promotes it.
        mockMvc.perform(put("/api/forms/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formDef(key,
                                "{\"id\":\"el1\",\"type\":\"image\","
                                        + "\"label\":\"Img\","
                                        + "\"src\":\"https://example.com/a.png\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishable").value(true))
                .andExpect(jsonPath("$.validations.length()").value(0));
        mockMvc.perform(post("/api/forms/" + key + "/publish")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.hasDraft").value(false));
        mockMvc.perform(get("/api/forms/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
        // Publish with no draft is idempotent on the published version.
        mockMvc.perform(post("/api/forms/" + key + "/publish")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void draftOverPublishedKeepsRuntimeOnOldVersion() throws Exception {
        String tenant = "gateb-over-published";
        String key = "gateBOver";
        String valid = "{\"key\":\"" + key + "\",\"name\":\"V1\","
                + "\"components\":[{\"id\":\"t\",\"type\":\"text\","
                + "\"variable\":\"note\"}],\"outcomes\":[{\"value\":\"s\"}]}";
        mockMvc.perform(put("/api/pages/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(valid.replace("\"name\":\"V1\"",
                                "\"name\":\"V1\",\"modelType\":\"page\","
                                        + "\"schemaVersion\":2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        mockMvc.perform(put("/api/pages/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pageDef(key, component("iframe"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.version").value(1));
        // Published read still v1 without the placeholder.
        mockMvc.perform(get("/api/pages/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.hasDraft").value(true))
                .andExpect(jsonPath("$.components[0].type").value("text"));
        mockMvc.perform(post("/api/pages/" + key + "/publish")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/pages/" + key + "/versions")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void legacyDeployStillValidatesAndClearsDraft() throws Exception {
        String tenant = "gateb-legacy";
        String key = "gateBLegacy";
        // Legacy PUT (no status/draft) with unconfigured element: 400.
        mockMvc.perform(put("/api/forms/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formDef(key, component("image"))
                                .replace("\"status\":\"DRAFT\",", "")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/forms/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formDef(key, component("image"))))
                .andExpect(status().isOk());
        // Legacy deploy of a valid definition publishes and clears draft.
        mockMvc.perform(put("/api/forms/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + key + "\",\"name\":\"Ok\","
                                + "\"components\":[{\"id\":\"t\","
                                + "\"type\":\"text\",\"variable\":\"note\"}],"
                                + "\"outcomes\":[{\"value\":\"s\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.hasDraft").value(false));
    }

    @Test
    void tenantAndPermissionGatesUnchangedForDraft() throws Exception {
        String tenant = "gateb-tenant-a";
        String key = "gateBSecret";
        String restricted = formDef(key, component("image"))
                .replace("\"components\"",
                        "\"allowedGroups\":[\"ke-toan\"],\"components\"");
        mockMvc.perform(put("/api/forms/" + key)
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS + ",ke-toan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(restricted))
                .andExpect(status().isOk());
        // Other tenant: draft invisible, publish 404.
        mockMvc.perform(get("/api/forms/" + key).param("draft", "true")
                        .header(USER, "u1").header(TENANT, "gateb-tenant-b")
                        .header(GROUPS, ACCESS + ",ke-toan"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/forms/" + key + "/publish")
                        .header(USER, "u1").header(TENANT, "gateb-tenant-b")
                        .header(GROUPS, ACCESS + ",ke-toan"))
                .andExpect(status().isNotFound());
        // Same tenant, outside allowedGroups: cannot read/overwrite/publish.
        mockMvc.perform(get("/api/forms/" + key).param("draft", "true")
                        .header(USER, "u2").header(TENANT, tenant)
                        .header(GROUPS, ACCESS + ",sales"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/forms/" + key)
                        .header(USER, "u2").header(TENANT, tenant)
                        .header(GROUPS, ACCESS + ",sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formDef(key, component("image"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/forms/" + key + "/publish")
                        .header(USER, "u2").header(TENANT, tenant)
                        .header(GROUPS, ACCESS + ",sales"))
                .andExpect(status().isForbidden());
        // No access-forms permission at all.
        mockMvc.perform(put("/api/forms/gateBNoPerm")
                        .header(USER, "u3").header(TENANT, tenant)
                        .header(GROUPS, "sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formDef("gateBNoPerm", component("image"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void draftStructuralMinimumsAndListSummary() throws Exception {
        String tenant = "gateb-structural";
        mockMvc.perform(put("/api/forms/gateBBad")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[1,2]"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/forms/gateBBad")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"other\",\"status\":\"DRAFT\","
                                + "\"components\":[]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/forms/gateBBad")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"gateBBad\",\"status\":\"WIP\","
                                + "\"components\":[]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/forms/gateBListed")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formDef("gateBListed", component("kanban"))))
                .andExpect(status().isOk());
        MvcResult list = mockMvc.perform(get("/api/forms")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isOk()).andReturn();
        boolean listed = false;
        for (JsonNode item : body(list).path("items")) {
            if ("gateBListed".equals(item.path("key").asString(null))) {
                listed = true;
                assertThat(item.path("status").asString(null))
                        .isEqualTo("DRAFT");
                assertThat(item.path("hasDraft").asBoolean()).isTrue();
            }
        }
        assertThat(listed).isTrue();
        mockMvc.perform(post("/api/forms/gateBMissing/publish")
                        .header(USER, "u1").header(TENANT, tenant)
                        .header(GROUPS, ACCESS))
                .andExpect(status().isNotFound());
    }

    private void assertNoExactDuplicates(JsonNode problems, String where) {
        assertThat(problems.isArray()).as(where).isTrue();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (JsonNode problem : problems) {
            assertThat(seen.add(problem.toString()))
                    .as("exact duplicate in %s: %s", where, problem)
                    .isTrue();
        }
    }

    @Test
    void exactDuplicateProblemsDedupedFormAndPage() throws Exception {
        // Seeded exact duplicates at the exception boundary: same
        // record twice collapses, a problem differing only by field
        // is a different problem and stays, order is preserved.
        var formProblem = com.example.spike.form.api.ValidationProblem
                .of("invalidIframe", "Iframe src is required")
                .withElement("el1", "iframe", "src", "components[0].src");
        var formOtherField = com.example.spike.form.api.ValidationProblem
                .of("invalidIframe", "Iframe src is required")
                .withElement("el1", "iframe", "href", "components[0].src");
        var formError = new com.example.spike.form.api.FormException(
                "definitionInvalid", 400, "invalid",
                List.of(formProblem, formProblem, formOtherField,
                        formProblem));
        assertThat(formError.getProblems())
                .containsExactly(formProblem, formOtherField);

        var pageProblem = com.example.spike.page.api.ValidationProblem
                .of("invalidIframe", "Iframe src is required")
                .withElement("el1", "iframe", "src", "components[0].src");
        var pageOtherField = com.example.spike.page.api.ValidationProblem
                .of("invalidIframe", "Iframe src is required")
                .withElement("el1", "iframe", "href", "components[0].src");
        var pageError = new com.example.spike.page.api.PageException(
                "definitionInvalid", 400, "invalid",
                List.of(pageProblem, pageProblem, pageOtherField));
        assertThat(pageError.getProblems())
                .containsExactly(pageProblem, pageOtherField);

        // HTTP surface: draft validations + publish problems[] carry
        // no exact duplicates for any seeded unconfigured type.
        String tenant = "gateb-dedup";
        for (String type : UNCONFIGURED.keySet()) {
            String key = "dedup" + type.replace("-", "");
            MvcResult draft = mockMvc.perform(put("/api/forms/" + key)
                            .header(USER, "u1").header(TENANT, tenant)
                            .header(GROUPS, ACCESS)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(formDef(key, component(type))))
                    .andExpect(status().isOk()).andReturn();
            assertNoExactDuplicates(body(draft).path("validations"),
                    "form draft " + type);
            MvcResult publish = mockMvc.perform(
                            post("/api/forms/" + key + "/publish")
                                    .header(USER, "u1").header(TENANT, tenant)
                                    .header(GROUPS, ACCESS))
                    .andExpect(status().isBadRequest()).andReturn();
            assertNoExactDuplicates(body(publish).path("problems"),
                    "form publish problems " + type);
            assertNoExactDuplicates(body(publish).path("validations"),
                    "form publish validations " + type);
            if (!"userEventListenerButton".equals(type)) {
                String pageKey = "dedupPage" + type.replace("-", "");
                MvcResult pageDraft = mockMvc.perform(
                                put("/api/pages/" + pageKey)
                                        .header(USER, "u1")
                                        .header(TENANT, tenant)
                                        .header(GROUPS, ACCESS)
                                        .contentType(
                                                MediaType.APPLICATION_JSON)
                                        .content(pageDef(pageKey,
                                                component(type))))
                        .andExpect(status().isOk()).andReturn();
                assertNoExactDuplicates(
                        body(pageDraft).path("validations"),
                        "page draft " + type);
                MvcResult pagePublish = mockMvc.perform(
                                post("/api/pages/" + pageKey + "/publish")
                                        .header(USER, "u1")
                                        .header(TENANT, tenant)
                                        .header(GROUPS, ACCESS))
                        .andExpect(status().isBadRequest()).andReturn();
                assertNoExactDuplicates(body(pagePublish).path("problems"),
                        "page publish problems " + type);
            }
        }
    }
}
