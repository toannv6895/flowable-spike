package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.spike.form.application.FormDefinitionService;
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
 * Matrix §11+§12 partials left after dev round 1 (wave 2, §19/§20 scope):
 * adv-1 event publish permissionGroups opt-in, adv-14 work-action execute
 * component permission, adv-11 subform formKey existence/cycle,
 * adv-12 page-level polling floor. Oracle: §7 fail-closed on the API/UI
 * we declare (§19.2 group 3) + validate⇔deploy for editor artifacts
 * (group 2); personas 3 (in-tenant, wrong group) and 1 (valid user).
 */
@SpringBootTest
class FormPageMatrixPartialsTest {

    private static final String FORM_KEY = "matrixPartialsForm";
    private static final String CHILD_KEY = "matrixPartialsChild";

    @Autowired private WebApplicationContext context;
    @Autowired private FormDefinitionService formDefinitionService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        formDefinitionService.deployForKeyInternal("default", FORM_KEY,
                objectMapper.readTree("""
                {"key":"%s","name":"Matrix partials","components":[
                  {"id":"note","type":"text","variable":"note"},
                  {"id":"evtBtn","type":"button","label":"Publish",
                   "permissionGroups":["matrix-admins"],
                   "actions":[{"kind":"event",
                     "channelKey":"matrixChannel",
                     "eventKey":"matrixEvent"}]},
                  {"id":"plainBtn","type":"button","label":"Plain"},
                  {"id":"wa","type":"work-action","label":"Work",
                   "permissionGroups":["matrix-admins"],
                   "actiondefinitionkey":{"id":"x_matrixWork",
                     "key":"matrixWork"}}],
                 "outcomes":[{"value":"save","primary":true}]}
                """.formatted(FORM_KEY)), null);
        formDefinitionService.deployForKeyInternal("default", CHILD_KEY,
                objectMapper.readTree("""
                {"key":"%s","name":"Child","components":[
                  {"id":"c","type":"text","variable":"c"}],
                 "outcomes":[{"value":"save","primary":true}]}
                """.formatted(CHILD_KEY)), null);
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String user, String groups) {
        return builder.header("X-User", user).header("X-Tenant", "default")
                .header("X-Groups", groups);
    }

    private String ref(String componentId) {
        return "\"componentRef\":{\"definitionKey\":\"" + FORM_KEY
                + "\",\"modelType\":\"form\",\"componentId\":\""
                + componentId + "\"}";
    }

    // --- adv-1 (event publish): no opt-in bypass ------------------------

    @Test
    void eventPublishCannotBypassComponentPermission() throws Exception {
        String url = "/api/event-registry/runtime/publish";
        String body = "{\"channelKey\":\"matrixChannel\","
                + "\"eventKey\":\"matrixEvent\",\"payload\":{}}";
        // No ref, caller lacks the protecting group: 403, not published.
        mockMvc.perform(as(post(url), "mallory", "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        // Ref to a component that does not declare the publish: 403.
        mockMvc.perform(as(post(url), "olivia",
                        "access-events,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.substring(0, body.length() - 1)
                                + "," + ref("plainBtn") + "}"))
                .andExpect(status().isForbidden());
        // Right component, missing group: 403.
        mockMvc.perform(as(post(url), "mallory", "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.substring(0, body.length() - 1)
                                + "," + ref("evtBtn") + "}"))
                .andExpect(status().isForbidden());
        // Guard: right component + group passes the permission gate
        // (runtime may still reject the undeployed channel, not 403).
        int guard = mockMvc.perform(as(post(url), "olivia",
                        "access-events,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.substring(0, body.length() - 1)
                                + "," + ref("evtBtn") + "}"))
                .andReturn().getResponse().getStatus();
        assertThat(guard).isNotEqualTo(403);
        // Guard: an event no component protects is not gated.
        int unprotected = mockMvc.perform(as(post(url), "mallory",
                        "access-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channelKey\":\"otherChannel\","
                                + "\"eventKey\":\"otherEvent\","
                                + "\"payload\":{}}"))
                .andReturn().getResponse().getStatus();
        assertThat(unprotected).isNotEqualTo(403);
    }

    // --- adv-14: work-action execute enforces component permission -----

    @Test
    void workActionExecuteCannotBypassComponentPermission()
            throws Exception {
        String url = "/api/platform-api/action-models/matrixWork/execute";
        // No ref, caller lacks the protecting group: 403.
        mockMvc.perform(as(post(url), "mallory", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        // Right component, missing group: 403.
        mockMvc.perform(as(post(url), "mallory", "access-forms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{" + ref("wa") + "}"))
                .andExpect(status().isForbidden());
        // Ref to a component not declaring the action: 403.
        mockMvc.perform(as(post(url), "olivia",
                        "access-forms,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{" + ref("plainBtn") + "}"))
                .andExpect(status().isForbidden());
        // Guard: right component + group passes the gate (the action
        // model itself may be absent in this test, but not 403).
        int guard = mockMvc.perform(as(post(url), "olivia",
                        "access-forms,matrix-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{" + ref("wa") + "}"))
                .andReturn().getResponse().getStatus();
        assertThat(guard).isNotEqualTo(403);
    }

    // --- adv-11: subform formKey must exist, no cycle ------------------

    @Test
    void subformFormKeyMustExistAndNotCycle() throws Exception {
        String ghost = """
                {"key":"matrixPartialsGhost","name":"Ghost","components":[
                  {"id":"sub","type":"subform","variable":"rows",
                   "repeat":true,"formKey":"noSuchForm"}],
                 "outcomes":[{"value":"save","primary":true}]}""";
        mockMvc.perform(as(post("/api/forms/matrixPartialsGhost/validate"),
                        "olivia", "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ghost))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"));
        // Deploy gives the same verdict (validate⇔deploy, §7.1).
        mockMvc.perform(as(post("/api/forms"), "olivia", "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ghost))
                .andExpect(status().isBadRequest());

        // Existing child form: valid.
        String ok = """
                {"key":"matrixPartialsParent","name":"Parent","components":[
                  {"id":"sub","type":"subform","variable":"rows",
                   "repeat":true,"formKey":"%s"}],
                 "outcomes":[{"value":"save","primary":true}]}
                """.formatted(CHILD_KEY);
        mockMvc.perform(as(post("/api/forms/matrixPartialsParent/validate"),
                        "olivia", "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON).content(ok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));

        // Cycle A→B→A: deploying B referencing A (which references B)
        // is rejected. A is deployed first referencing the child, then
        // re-pointed at B only after B exists is impossible without a
        // cycle, so build it directly: deploy cycleA→child, deploy
        // cycleB→cycleA, then cycleA→cycleB must fail.
        deployForm("matrixCycleA", CHILD_KEY);
        deployForm("matrixCycleB", "matrixCycleA");
        String cycle = """
                {"key":"matrixCycleA","name":"A","components":[
                  {"id":"sub","type":"subform","variable":"rows",
                   "repeat":true,"formKey":"matrixCycleB"}],
                 "outcomes":[{"value":"save","primary":true}]}""";
        mockMvc.perform(as(post("/api/forms/matrixCycleA/validate"),
                        "olivia", "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cycle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"));
    }

    private void deployForm(String key, String subformKey) throws Exception {
        formDefinitionService.deployForKeyInternal("default", key,
                objectMapper.readTree("""
                {"key":"%s","name":"%s","components":[
                  {"id":"sub","type":"subform","variable":"rows",
                   "repeat":true,"formKey":"%s"}],
                 "outcomes":[{"value":"save","primary":true}]}
                """.formatted(key, key, subformKey)), null);
    }

    // --- adv-12: page polling floor matches the form contract ----------

    @Test
    void pagePollingSecondsHasSameFloorAsForm() throws Exception {
        String page = """
                {"key":"matrixPartialsPage","name":"Page",
                 "pollingSeconds":1,"components":[
                  {"id":"t","type":"text","variable":"t"}]}""";
        mockMvc.perform(as(post("/api/pages/matrixPartialsPage/validate"),
                        "olivia", "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(page))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("error"));
        String okPage = page.replace("\"pollingSeconds\":1",
                "\"pollingSeconds\":30");
        mockMvc.perform(as(post("/api/pages/matrixPartialsPage/validate"),
                        "olivia", "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(okPage))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validationStatus").value("valid"));
    }
}
