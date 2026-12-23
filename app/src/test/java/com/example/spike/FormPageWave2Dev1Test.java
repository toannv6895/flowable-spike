package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Wave-2 dev round-1 regression tests for the voted form-page findings
 * runtime-1/2, adversarial-1/3 (condition graph, delete ghost, long
 * name/key, workspace-app config fail-closed).
 */
// Governance fail-closed fixture: explicit designer-group legacy
// owner opt-in + isolated DB (shipped default is group:admin).
@SpringBootTest(properties = {
        "spike.governance.legacy-app-owner=group:access-modeling-write",
        "spring.datasource.url=jdbc:h2:mem:govfix-formdev1;DB_CLOSE_DELAY=-1"})
class FormPageWave2Dev1Test {

    private static final String GROUPS =
            "access-forms,access-design,access-modeling-write,access-hub";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;
    private String tenant;
    private String prefix;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        long stamp = System.nanoTime();
        tenant = "army-form-page-dev1-" + stamp;
        prefix = "armyFormPageDev1" + stamp;
    }

    private MockHttpServletRequestBuilder as(
            MockHttpServletRequestBuilder builder) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", GROUPS);
    }

    private String formWith(String key, String components) {
        return "{\"key\":\"" + key + "\",\"name\":\"T\",\"components\":["
                + components + "],\"outcomes\":[{\"value\":\"submit\","
                + "\"primary\":true}]}";
    }

    private String validateBody(String key, String components)
            throws Exception {
        return mvc.perform(as(post("/api/forms/" + key + "/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formWith(key, components)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** runtime-1: dangling visibleWhen/requiredWhen must not validate. */
    @Test
    void danglingConditionReferenceIsInvalid() throws Exception {
        String body = validateBody(prefix + "Dangle",
                "{\"id\":\"c1\",\"type\":\"text\",\"variable\":\"a\","
                        + "\"label\":\"A\",\"visibleWhen\":{\"op\":\"eq\","
                        + "\"variable\":\"ghost\",\"value\":1}},"
                        + "{\"id\":\"c2\",\"type\":\"text\",\"variable\":\"b\","
                        + "\"label\":\"B\",\"requiredWhen\":{\"op\":\"eq\","
                        + "\"variable\":\"ghost2\",\"value\":1}}");
        assertTrue(body.contains("\"validationStatus\":\"error\""), body);
        assertTrue(body.contains("danglingConditionReference"), body);
    }

    /** runtime-1: mutual visibleWhen cycle + self reference are invalid. */
    @Test
    void conditionCycleIsInvalid() throws Exception {
        String cycle = validateBody(prefix + "Cycle",
                "{\"id\":\"c1\",\"type\":\"text\",\"variable\":\"a\","
                        + "\"label\":\"A\",\"visibleWhen\":{\"op\":\"eq\","
                        + "\"variable\":\"b\",\"value\":\"y\"}},"
                        + "{\"id\":\"c2\",\"type\":\"text\",\"variable\":\"b\","
                        + "\"label\":\"B\",\"visibleWhen\":{\"op\":\"eq\","
                        + "\"variable\":\"a\",\"value\":\"x\"}}");
        assertTrue(cycle.contains("\"validationStatus\":\"error\""), cycle);
        assertTrue(cycle.contains("conditionCycle"), cycle);

        String self = validateBody(prefix + "Self",
                "{\"id\":\"c1\",\"type\":\"text\",\"variable\":\"a\","
                        + "\"label\":\"A\",\"visibleWhen\":{\"op\":\"notEmpty\","
                        + "\"variable\":\"a\"}}");
        assertTrue(self.contains("conditionCycle"), self);
    }

    /** runtime-1: a condition on a bound sibling still validates. */
    @Test
    void boundConditionReferenceStaysValid() throws Exception {
        String body = validateBody(prefix + "Bound",
                "{\"id\":\"c1\",\"type\":\"checkbox\",\"variable\":\"flag\","
                        + "\"label\":\"Flag\"},"
                        + "{\"id\":\"c2\",\"type\":\"text\",\"variable\":\"a\","
                        + "\"label\":\"A\",\"visibleWhen\":{\"op\":\"eq\","
                        + "\"variable\":\"flag\",\"value\":true},"
                        + "\"requiredWhen\":{\"op\":\"eq\","
                        + "\"variable\":\"flag\",\"value\":true}}");
        assertTrue(body.contains("\"validationStatus\":\"valid\""), body);
    }

    /** runtime-2: delete removes the Design registry entry too. */
    @Test
    void deleteRemovesDesignRegistryEntry() throws Exception {
        String key = prefix + "Ghost";
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formWith(key,
                                "{\"id\":\"c1\",\"type\":\"text\","
                                        + "\"variable\":\"x\",\"label\":\"X\"}")))
                .andExpect(status().isOk());
        mvc.perform(as(get("/api/design/models/" + key).param("type", "form")))
                .andExpect(status().isOk());
        mvc.perform(as(delete("/api/forms/" + key)))
                .andExpect(status().isNoContent());
        mvc.perform(as(get("/api/forms/" + key)))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/design/models/" + key).param("type", "form")))
                .andExpect(status().isNotFound());
        String models = mvc.perform(as(get("/api/design/models")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(models.contains(key), models);
    }

    /** adversarial-1: over-length name/key rejected by validate, never 500. */
    @Test
    void longNameAndKeyAreRejectedNot500() throws Exception {
        String longName = "n".repeat(3000);
        String body = mvc.perform(as(post("/api/forms/" + prefix + "Long/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + prefix + "Long\",\"name\":{\"vi\":\""
                                + longName + "\"},\"components\":[{\"id\":\"c1\","
                                + "\"type\":\"text\",\"variable\":\"x\","
                                + "\"label\":\"X\"}]}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(body.contains("nameTooLong"), body);

        String longKey = "k".repeat(500);
        mvc.perform(as(post("/api/forms"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(formWith(longKey,
                                "{\"id\":\"c1\",\"type\":\"text\","
                                        + "\"variable\":\"x\",\"label\":\"X\"}")))
                .andExpect(status().isBadRequest());

        String pageBody = mvc.perform(as(post("/api/pages/" + prefix + "Pg/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + prefix + "Pg\",\"modelType\":\"page\","
                                + "\"name\":{\"vi\":\"" + longName + "\"},"
                                + "\"components\":[{\"id\":\"h1\",\"type\":\"heading\","
                                + "\"label\":\"Hi\"}]}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(pageBody.contains("nameTooLong"), pageBody);
    }

    /** adversarial-3: workspace-app config without identity/group is 403. */
    @Test
    void workspaceAppConfigFailsClosed() throws Exception {
        mvc.perform(get("/api/design/apps/default/workspace-app"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/design/apps/default/workspace-app")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/design/apps/default/workspace-app")
                        .header("X-User", "someone")
                        .header("X-Groups", "viewers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    /** ui-5: seed Workspace App menu label is Vietnamese. */
    @Test
    void seedWorkspaceAppMenuLabelIsVietnamese() throws Exception {
        String body = mvc.perform(get("/api/workspace-apps")
                        .header("X-User", "olivia")
                        .header("X-Groups", GROUPS))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("Demo validation"), body);
    }
}
