package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.masterdata.api.MasterDataService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Inspect/Hub parity ih-hub slice: tenant variables (sensitive
 * write-only), six read panels over real rows, incidents
 * projection, batches, system-info/health and permission-filtered
 * global search. Persona/tenant matrix per qa-matrix.md.
 */
@SpringBootTest
class HubParity20261224Test {

    private static final String OPERATOR = "access-hub";
    private static final String READER = "access-hub-readonly";
    private static final String NO_HUB = "access-work";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired MasterDataService masterData;
    @Autowired RepositoryService repositoryService;
    @Autowired RuntimeService runtimeService;
    @Autowired ManagementService managementService;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "ihhub-" + System.nanoTime();
    private final String other = "ihhub-other-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void tenantVariablesSensitiveWriteOnlyAndTenantIsolated()
            throws Exception {
        // Empty identity and non-hub user: 403, no bypass.
        mvc.perform(get("/api/hub/tenant-variables"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/hub/tenant-variables"), NO_HUB, tenant))
                .andExpect(status().isForbidden());
        // Custom read-only permission reads, cannot write.
        mvc.perform(as(put("/api/hub/tenant-variables/region")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"eu\"}"),
                        "hub:tenant-variable:read", tenant))
                .andExpect(status().isForbidden());
        // Reader cannot write either.
        mvc.perform(as(put("/api/hub/tenant-variables/region")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"eu\"}"), READER, tenant))
                .andExpect(status().isForbidden());

        JsonNode plain = ok(put("/api/hub/tenant-variables/region")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":\"eu-west\"}"), OPERATOR, tenant);
        assertThat(plain.path("value").asText()).isEqualTo("eu-west");
        assertThat(plain.path("sensitive").asBoolean()).isFalse();

        String secretValue = "s3cr3t-" + suffix;
        JsonNode sensitive = ok(put("/api/hub/tenant-variables/apiKey")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":\"" + secretValue
                        + "\",\"sensitive\":true}"), OPERATOR, tenant);
        assertThat(sensitive.path("value").asText())
                .isEqualTo("[redacted]");
        // Secret-looking key is forced sensitive without the flag.
        JsonNode forced = ok(put("/api/hub/tenant-variables/dbPassword")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":\"" + secretValue + "\"}"),
                OPERATOR, tenant);
        assertThat(forced.path("sensitive").asBoolean()).isTrue();
        assertThat(forced.path("value").asText())
                .isEqualTo("[redacted]");

        JsonNode list = ok(get("/api/hub/tenant-variables"),
                "hub:tenant-variable:read", tenant);
        assertThat(list.path("total").asLong()).isEqualTo(3);
        assertThat(list.toString()).doesNotContain(secretValue);
        // Reader sees masked values too.
        JsonNode readerList = ok(get("/api/hub/tenant-variables"),
                READER, tenant);
        assertThat(readerList.toString()).doesNotContain(secretValue);

        // Other tenant: empty list, 404 on get/delete, original intact.
        JsonNode otherList = ok(get("/api/hub/tenant-variables"),
                OPERATOR, other);
        assertThat(otherList.path("total").asLong()).isZero();
        mvc.perform(as(get("/api/hub/tenant-variables/region"),
                OPERATOR, other)).andExpect(status().isNotFound());
        mvc.perform(as(delete("/api/hub/tenant-variables/region"),
                OPERATOR, other)).andExpect(status().isNotFound());
        assertThat(ok(get("/api/hub/tenant-variables/region"),
                OPERATOR, tenant).path("value").asText())
                .isEqualTo("eu-west");

        // Hostile keys and oversized values: 400.
        for (String bad : List.of("9abc", "a b", "a".repeat(101))) {
            mvc.perform(as(put("/api/hub/tenant-variables/" + bad)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"value\":\"x\"}"),
                            OPERATOR, tenant))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(as(put("/api/hub/tenant-variables/big")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"" + "x".repeat(9000)
                                + "\"}"), OPERATOR, tenant))
                .andExpect(status().isBadRequest());

        // Audit carries the action, never the sensitive value.
        JsonNode audit = ok(get("/api/hub/audit")
                .param("category", "HUB").param("limit", "200"),
                OPERATOR, tenant);
        assertThat(audit.toString()).contains("tenant-variable.set");
        assertThat(audit.toString()).doesNotContain(secretValue);

        // Delete own key; second delete is 404.
        ok(delete("/api/hub/tenant-variables/region"), OPERATOR, tenant);
        mvc.perform(as(delete("/api/hub/tenant-variables/region"),
                OPERATOR, tenant)).andExpect(status().isNotFound());
    }

    @Test
    void panelsReadRealRowsAndUnavailableSourcesAreHonest()
            throws Exception {
        seedPanelRows();
        String panelOnly = "hub:panel:decisions:read";

        JsonNode decisions = ok(get("/api/hub/panels/decisions"),
                panelOnly, tenant);
        assertThat(decisions.path("sourceAvailable").asBoolean())
                .isTrue();
        assertThat(decisions.toString()).contains("loanDecision" + suffix);
        assertThat(decisions.toString())
                .doesNotContain("inputs_json");
        // Custom role: other panels 403.
        mvc.perform(as(get("/api/hub/panels/master-data"),
                panelOnly, tenant)).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/hub/panels/sla-audit"),
                panelOnly, tenant)).andExpect(status().isForbidden());
        // Unknown / case-variant panel: 404 for operator.
        mvc.perform(as(get("/api/hub/panels/nope"), OPERATOR, tenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/hub/panels/Decisions"), OPERATOR,
                tenant)).andExpect(status().isNotFound());
        // Paging guards.
        mvc.perform(as(get("/api/hub/panels/decisions")
                        .param("page", "-1"), OPERATOR, tenant))
                .andExpect(status().isBadRequest());
        JsonNode clamped = ok(get("/api/hub/panels/decisions")
                .param("perPage", "10000"), OPERATOR, tenant);
        assertThat(clamped.path("perPage").asInt()).isEqualTo(100);

        JsonNode master = ok(get("/api/hub/panels/master-data"),
                READER, tenant);
        assertThat(master.toString()).contains("regions" + suffix);
        JsonNode forms = ok(get("/api/hub/panels/form-instances"),
                OPERATOR, tenant);
        assertThat(forms.toString()).contains("leaveForm" + suffix);
        JsonNode sla = ok(get("/api/hub/panels/sla-audit"),
                OPERATOR, tenant);
        assertThat(sla.toString()).contains("BREACHED" + suffix);

        JsonNode sequenceValues = ok(
                get("/api/hub/panels/sequence-values"), OPERATOR, tenant);
        assertThat(sequenceValues.path("sourceAvailable").asBoolean())
                .isTrue();
        for (String unavailable : List.of("action-instances")) {
            JsonNode panel = ok(get("/api/hub/panels/" + unavailable),
                    OPERATOR, tenant);
            assertThat(panel.path("sourceAvailable").asBoolean())
                    .as(unavailable).isFalse();
            assertThat(panel.path("items").size()).isZero();
            assertThat(panel.path("total").asLong()).isZero();
        }

        // Tenant isolation: other tenant sees none of the seeded rows.
        JsonNode otherDecisions = ok(get("/api/hub/panels/decisions"),
                OPERATOR, other);
        assertThat(otherDecisions.toString())
                .doesNotContain("loanDecision" + suffix);
    }

    @Test
    void incidentsBatchesSystemInfoAndSearch() throws Exception {
        seedPanelRows();
        ok(put("/api/hub/tenant-variables/searchableKey" + suffix)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":\"v\"}"), OPERATOR, tenant);

        // Real dead-letter incident via failing async service task.
        String key = "ihHubAsync" + suffix;
        deployFailing(key);
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey(key).tenantId(tenant)
                .variable("hubShouldFail", true).start();
        String jobId = null;
        for (int i = 0; i < 600 && jobId == null; i++) {
            var dead = managementService.createDeadLetterJobQuery()
                    .processInstanceId(process.getId()).list();
            if (!dead.isEmpty()) {
                jobId = dead.get(0).getId();
            } else {
                Thread.sleep(100);
            }
        }
        assertThat(jobId).as("dead-letter job").isNotNull();

        JsonNode incidents = ok(get("/api/hub/incidents"),
                OPERATOR, tenant);
        assertThat(incidents.path("projection").asBoolean()).isTrue();
        assertThat(incidents.toString()).contains(jobId);
        assertThat(incidents.toString()).contains("dead-letter");
        JsonNode otherIncidents = ok(get("/api/hub/incidents"),
                OPERATOR, other);
        assertThat(otherIncidents.toString()).doesNotContain(jobId);
        mvc.perform(as(get("/api/hub/incidents"), NO_HUB, tenant))
                .andExpect(status().isForbidden());

        // Projection honesty: deleting the dead-letter job through
        // Hub Jobs removes the incident.
        ok(deleteJob(jobId), OPERATOR, tenant);
        JsonNode after = ok(get("/api/hub/incidents"), OPERATOR, tenant);
        assertThat(after.toString()).doesNotContain(jobId);

        JsonNode batches = ok(get("/api/hub/batches"), READER, tenant);
        assertThat(batches.has("items")).isTrue();
        assertThat(batches.has("sourceAvailable")).isTrue();

        JsonNode system = ok(get("/api/hub/system-info"),
                READER, tenant);
        assertThat(system.path("health").path("db").asText())
                .isEqualTo("up");
        assertThat(system.path("health").path("engine").asText())
                .isEqualTo("up");
        assertThat(system.has("counts")).isTrue();
        assertThat(system.toString().toLowerCase())
                .doesNotContain("jdbc").doesNotContain("password")
                .doesNotContain("secret");
        mvc.perform(as(get("/api/hub/system-info"),
                "hub:panel:decisions:read", tenant))
                .andExpect(status().isForbidden());

        // Global search: operator sees sections, panel-only custom
        // role sees only decisions, no tenant-variable leakage.
        JsonNode search = ok(get("/api/hub/search")
                .param("q", suffix), OPERATOR, tenant);
        assertThat(search.toString()).contains("tenant-variables");
        assertThat(search.toString()).contains("decisions");
        assertThat(search.toString()).contains("master-data");
        JsonNode narrow = ok(get("/api/hub/search").param("q", suffix),
                "hub:panel:decisions:read", tenant);
        assertThat(narrow.toString()).contains("decisions");
        assertThat(narrow.toString())
                .doesNotContain("tenant-variables")
                .doesNotContain("master-data")
                .doesNotContain("searchableKey");
        mvc.perform(as(get("/api/hub/search").param("q", suffix),
                NO_HUB, tenant)).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/hub/search"), OPERATOR, tenant))
                .andExpect(status().isBadRequest());
    }

    private AbstractMockHttpServletRequestBuilder deleteJob(
            String jobId) {
        return org.springframework.test.web.servlet.request
                .MockMvcRequestBuilders
                .post("/api/hub/jobs/bpmn/deadletter/" + jobId
                        + "/actions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"delete\","
                        + "\"reason\":\"ih-hub test cleanup\"}");
    }

    private void seedPanelRows() {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("insert into decision_audit (id, tenant_id, source,"
                        + " decision_service_key, decision_key, actor,"
                        + " failed, duration_ms, created_at)"
                        + " values (?, ?, 'dmn', ?, ?, 'olivia', false,"
                        + " 12, ?)",
                "dec-" + suffix, tenant, "loanSvc" + suffix,
                "loanDecision" + suffix, now);
        jdbc.update("insert into form_submission (definition_version,"
                        + " created_at, variables_json, actor, form_key,"
                        + " outcome, tenant_id)"
                        + " values (1, ?, '{}', 'olivia', ?, 'submit', ?)",
                now, "leaveForm" + suffix, tenant);
        jdbc.update("insert into sla_audit_event (created_at, detail,"
                        + " actor, event_type, tenant_id)"
                        + " values (?, 'breach detail', 'system', ?, ?)",
                now, "BREACHED" + suffix, tenant);
        masterData.importCollection(new MasterDataCollection(
                "regions" + suffix, "Regions " + suffix, tenant, 1,
                List.of(new MasterDataCollection.Item("eu", "EU",
                        "eu", 1, false, null))), "replace");
    }

    private void deployFailing(String key) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <serviceTask id="work" name="Work" flowable:async="true"
                        flowable:failedJobRetryTimeCycleValue="R3/PT1S"
                        flowable:expression="${hubShouldFail ? armyMissingBean.fail() : execution.setVariable('hubJobRan', true)}"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                    <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key, key);
        repositoryService.createDeployment().tenantId(tenant)
                .name(key).addString(key + ".bpmn20.xml", xml).deploy();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder,
            String groups, String tenantId) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String groups, String tenantId) throws Exception {
        String body = mvc.perform(as(builder, groups, tenantId))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return mapper.readTree(body);
    }
}
