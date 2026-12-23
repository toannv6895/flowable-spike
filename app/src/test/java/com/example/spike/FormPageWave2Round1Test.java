package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-2 round-1 regression tests for the voted form-page findings
 * form-page-qa-adversarial-1..7 and form-page-qa-ui-5 (deep-link registry).
 */
// Governance fail-closed fixture: explicit designer-group legacy
// owner opt-in + isolated DB (shipped default is group:admin).
@SpringBootTest(properties = {
        "spike.governance.legacy-app-owner=group:access-modeling-write",
        "spring.datasource.url=jdbc:h2:mem:govfix-formround1;DB_CLOSE_DELAY=-1"})
class FormPageWave2Round1Test {

    private static final String GROUPS =
            "access-forms,access-design,access-modeling-write,access-hub";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private String tenant;
    private String prefix;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        long stamp = System.nanoTime();
        tenant = "army-form-page-dev-" + stamp;
        prefix = "armyFormPageDev" + stamp;
    }

    private MockHttpServletRequestBuilder as(
            MockHttpServletRequestBuilder builder) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", GROUPS);
    }

    private String formJson(String key, String name) {
        return "{\"key\":\"" + key + "\",\"name\":\"" + name + "\","
                + "\"components\":[{\"id\":\"c1\",\"type\":\"text\","
                + "\"variable\":\"x\",\"label\":\"X\"}],"
                + "\"outcomes\":[{\"value\":\"submit\",\"primary\":true}]}";
    }

    private String pageJson(String key, String name) {
        return "{\"key\":\"" + key + "\",\"modelType\":\"page\","
                + "\"schemaVersion\":2,\"name\":\"" + name + "\","
                + "\"outcomes\":[],\"components\":[{\"id\":\"h1\","
                + "\"type\":\"heading\",\"label\":\"Hi\"}]}";
    }

    /** adversarial-1: missing/stale expectedVersion is 409, never overwrite. */
    @Test
    void putWithoutOrWithStaleVersionConflicts() throws Exception {
        String key = prefix + "Form";
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formJson(key, "v1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        // PUT without any version -> 409, stored definition unchanged.
        mvc.perform(as(put("/api/forms/" + key))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formJson(key, "OVERWRITTEN")))
                .andExpect(status().isConflict());
        mvc.perform(as(get("/api/forms/" + key)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("v1"))
                .andExpect(jsonPath("$.version").value(1));

        // Correct expectedVersion saves v2; replaying it (stale) conflicts.
        String v2 = formJson(key, "v2").replace("}",
                ",\"expectedVersion\":1}");
        mvc.perform(as(put("/api/forms/" + key))
                        .contentType(MediaType.APPLICATION_JSON).content(v2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
        mvc.perform(as(put("/api/forms/" + key))
                        .contentType(MediaType.APPLICATION_JSON).content(v2))
                .andExpect(status().isConflict());
        // Echoed body version counts as the expectation too.
        String v3 = formJson(key, "v3").replace("}", ",\"version\":2}");
        mvc.perform(as(put("/api/forms/" + key))
                        .contentType(MediaType.APPLICATION_JSON).content(v3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3));

        // Same contract for pages.
        String pageKey = prefix + "Page";
        mvc.perform(as(post("/api/pages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pageJson(pageKey, "p1")))
                .andExpect(status().isOk());
        mvc.perform(as(put("/api/pages/" + pageKey))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pageJson(pageKey, "OVERWRITTEN")))
                .andExpect(status().isConflict());
        mvc.perform(as(get("/api/pages/" + pageKey)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("p1"));
    }

    /** adversarial-2: no identity headers grants nothing on any verb. */
    @Test
    void noIdentityHeadersFailClosed() throws Exception {
        String key = prefix + "Auth";
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formJson(key, "v1")))
                .andExpect(status().isOk());

        mvc.perform(get("/api/forms/" + key))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/forms/" + key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formJson(key, "NH-HACK")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/forms/" + key))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/forms/files"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/pages/" + key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pageJson(key, "NH-HACK")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/workspace-apps/loan/pages/dashboard/favorite")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"favorite\":true}"))
                .andExpect(status().isForbidden());

        // The definition survived every unauthenticated attempt.
        mvc.perform(as(get("/api/forms/" + key)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("v1"));
    }

    /** adversarial-3/4/5: validate catches broken condition/binding/key. */
    @Test
    void validateCatchesBrokenConditionBindingEmptyAndKey() throws Exception {
        String badCondition = "{\"key\":\"" + prefix + "Bad\",\"name\":\"Bad\","
                + "\"components\":[{\"id\":\"c1\",\"type\":\"text\","
                + "\"variable\":\"x\",\"label\":\"X\","
                + "\"visibleWhen\":{\"op\":\"eq\",\"variable\":\"@@bad@@\","
                + "\"value\":1}}],"
                + "\"outcomes\":[{\"value\":\"submit\",\"primary\":true}]}";
        mvc.perform(as(post("/api/forms/" + prefix + "Bad/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badCondition))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"));
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badCondition))
                .andExpect(status().isBadRequest());

        String badBinding = "{\"key\":\"" + prefix + "Bind\",\"name\":\"Bind\","
                + "\"components\":[{\"id\":\"c1\",\"type\":\"text\","
                + "\"variable\":\"x\",\"label\":\"{{evil()}}\"}],"
                + "\"outcomes\":[{\"value\":\"submit\",\"primary\":true}]}";
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badBinding))
                .andExpect(status().isBadRequest());

        // Empty components are not deployable.
        String empty = "{\"key\":\"" + prefix + "Empty\",\"name\":\"Empty\","
                + "\"components\":[],\"outcomes\":[]}";
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON).content(empty))
                .andExpect(status().isBadRequest());

        // Key grammar: spaces/'!' rejected for form and page.
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formJson("bad key with spaces!", "Bad")))
                .andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/pages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pageJson("bad key!", "Bad")))
                .andExpect(status().isBadRequest());

        // A form with no outcomes accepts no outcome at submit.
        String noOutcomes = "{\"key\":\"" + prefix + "NoOut\","
                + "\"name\":\"NoOut\",\"components\":[{\"id\":\"c1\","
                + "\"type\":\"text\",\"variable\":\"x\",\"label\":\"X\"}],"
                + "\"outcomes\":[]}";
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(noOutcomes))
                .andExpect(status().isOk());
        mvc.perform(as(post("/api/forms/" + prefix + "NoOut/submit"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"approve\","
                                + "\"variables\":{\"x\":\"1\"}}"))
                .andExpect(status().isUnprocessableEntity());
    }

    /** adversarial-6: deploy/overwrite/delete land in unified audit. */
    @Test
    void definitionChangesAreAudited() throws Exception {
        String key = prefix + "Audit";
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formJson(key, "v1")))
                .andExpect(status().isOk());
        String v2 = formJson(key, "v2").replace("}",
                ",\"expectedVersion\":1}");
        mvc.perform(as(put("/api/forms/" + key))
                        .contentType(MediaType.APPLICATION_JSON).content(v2))
                .andExpect(status().isOk());
        mvc.perform(as(delete("/api/forms/" + key)))
                .andExpect(status().isNoContent());

        String body = mvc.perform(as(get("/api/audit").param("q", key)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode items = mapper.readTree(body).path("items");
        int deploys = 0;
        int deletes = 0;
        for (JsonNode item : items) {
            String action = item.path("action").asText("");
            if ("form.deploy".equals(action)) {
                deploys++;
                assertEquals("olivia", item.path("actor").asText());
                assertEquals(key, item.path("resourceId").asText());
            }
            if ("form.delete".equals(action)) {
                deletes++;
            }
        }
        assertEquals(2, deploys, body);
        assertEquals(1, deletes, body);
    }

    /** adversarial-7: served Content-Type comes from the extension. */
    @Test
    void uploadContentTypeIsNotTrusted() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "x.txt",
                "text/html", "<script>alert(1)</script>".getBytes());
        String body = mvc.perform(multipart("/api/forms/files").file(file)
                        .header("X-User", "olivia")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", GROUPS))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode stored = mapper.readTree(body);
        assertEquals("text/plain", stored.path("contentType").asText(), body);
        String fileId = stored.path("fileId").asText();
        String served = mvc.perform(as(get("/api/forms/files/" + fileId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentType();
        assertTrue(served != null && served.startsWith("text/plain"), served);
    }

    /** ui-5: API-deployed form/page is registered for the Design deep-link. */
    @Test
    void deployedFormIsRegisteredInDesign() throws Exception {
        String key = prefix + "Deep";
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formJson(key, "Deep link form")))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/design/models/" + key)
                        .param("type", "form")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.type").value("form"));
    }
}
