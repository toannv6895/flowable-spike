package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** HTTP tests for the design registry: seed, versioning, filters, tenant isolation. */
// Explicit opt-in (QA security fix 2026-12-23): this suite exercises
// the seed app as a designer, so it opts into a designer-group
// legacy owner in test config only. The shipped default is
// group:admin in every profile, dev included.
@SpringBootTest(properties =
        "spike.governance.legacy-app-owner=group:access-modeling-write")
class DesignHttpTest {

    private static final String TENANT = "X-Tenant";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void seedWorkspaceAppAndModelsVisible() throws Exception {
        mockMvc.perform(get("/api/design/workspaces").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='default')].name").isNotEmpty());
        mockMvc.perform(get("/api/design/apps?workspaceKey=default").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='loanApp')].workspaceKey").value("default"));
        mockMvc.perform(get("/api/design/models?appKey=loanApp").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='loanApplication')].type").value("form"))
                .andExpect(jsonPath("$[?(@.key=='customerService')].type").value("service"))
                .andExpect(jsonPath("$[?(@.key=='loanApplicationSLA')].type").value("sla"))
                .andExpect(jsonPath("$[?(@.key=='customerOnboarding')].type").value("bpmn"))
                .andExpect(jsonPath("$[?(@.key=='loanApproved')].type").value("event"))
                .andExpect(jsonPath("$[?(@.key=='loanDisbursed')].type").value("event"))
                .andExpect(jsonPath("$[?(@.key=='orderPlaced')].type").value("event"))
                .andExpect(jsonPath("$[?(@.key=='loanInternalInbound')].type").value("channel"))
                .andExpect(jsonPath("$[?(@.key=='loanInternalOutbound')].type").value("channel"))
                .andExpect(jsonPath("$[?(@.key=='orderWebhookInbound')].refKey")
                        .value("orderWebhookInbound"));
        mockMvc.perform(get("/api/design/models/customerOnboarding?type=bpmn").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isNotEmpty());
    }

    @Test
    void modelFiltersByTypeAndQuery() throws Exception {
        mockMvc.perform(get("/api/design/models?type=form").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.type!='form')]").isEmpty());
        mockMvc.perform(get("/api/design/models?q=customer").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='customerService')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.key=='loanApplication')]").isEmpty());
    }

    @Test
    void createModelVersionsAndRejectsUnknownType() throws Exception {
        mockMvc.perform(post("/api/design/models").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"designTestForm","name":"Design Test Form","type":"form",
                                 "workspaceKey":"default","appKey":"loanApp"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.refKey").value("designTestForm"));
        mockMvc.perform(post("/api/design/models").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"designTestForm","name":"Design Test Form v2","type":"form","expectedVersion":1,
                                 "workspaceKey":"default","appKey":"loanApp"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(get("/api/design/models/designTestForm?type=form").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Design Test Form v2"))
                .andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(post("/api/design/models").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"badType","name":"Bad","type":"nope",
                                 "workspaceKey":"default","appKey":"loanApp"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("DESIGN_INVALID"));
    }

    @Test
    void eventAndChannelModelsFilterAndCreate() throws Exception {
        mockMvc.perform(get("/api/design/models?type=event").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.type!='event')]").isEmpty())
                .andExpect(jsonPath("$[?(@.key=='loanApproved')]").isNotEmpty());
        mockMvc.perform(get("/api/design/models?type=channel&q=loanInternal")
                        .header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='loanInternalInbound')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.key=='orderWebhookInbound')]").isEmpty());
        mockMvc.perform(post("/api/design/models").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"designTestEvent","name":"Design Test Event","type":"event",
                                 "workspaceKey":"default","appKey":"loanApp"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("event"))
                .andExpect(jsonPath("$.refKey").value("designTestEvent"));
        mockMvc.perform(post("/api/design/models").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"designTestChannel","name":"Design Test Channel",
                                 "type":"channel","workspaceKey":"default","appKey":"loanApp"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("channel"));
    }

    @Test
    void tenantIsolationHidesSeedAndCreatedModels() throws Exception {
        mockMvc.perform(get("/api/design/workspaces").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "other-tenant"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/api/design/models").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "other-tenant"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get("/api/design/models/loanApplication?type=form")
                        .header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "other-tenant"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/design/apps/loanApp").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "other-tenant"))
                .andExpect(status().isNotFound());
        // Cannot attach a model to another tenant's workspace/app.
        mockMvc.perform(post("/api/design/models").header("X-User", "alice").header("X-Groups", "access-modeling-write").header(TENANT, "other-tenant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"sneaky","name":"Sneaky","type":"form",
                                 "workspaceKey":"default","appKey":"loanApp"}
                                """))
                .andExpect(status().isNotFound());
    }
}
