package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.example.spike.engineshared.api.ServiceReferencePort;
import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceExecutionLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Step 3 regression pins for the serviceregistry api contract:
 * {@code exists} is exact-tenant (no defaulting, no JSON parsing),
 * the BPMN validator warning follows it, and the execution-log DTO
 * keeps tenant isolation plus the published JSON field shape.
 */
@SpringBootTest
class ServiceRegistryApiContractStep3Test {

    private static final String TENANT = "step3-tenant";
    private static final String LOG_TENANT = "step3-log-tenant";
    private static final String OTHER_TENANT = "step3-other-tenant";
    private static final String SECRET_VALUE = "step3-secret-value-must-not-leak";

    @Autowired
    private ServiceDefinitionService definitions;
    @Autowired
    private ServiceExecutionLog executionLog;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void existsIsExactTenantAndDoesNotParseDefinitionJson() {
        definitions.deploy(new ServiceDefinition("step3ExistsService", "step3", "REST",
                TENANT, 0, "http://stub.local", ServiceDefinition.AuthProfile.none(),
                List.of(), Map.of("ping", new ServiceDefinition.OperationDefinition(
                        "ping", "execute", "GET", "/ping", Map.of(), null,
                        List.of(), List.of(), List.of(), null, null, null))));
        jdbc.update("insert into sr_service_definition"
                        + " (tenant_id, service_key, version, definition_json, deployed_at)"
                        + " values (?, ?, 1, ?, ?)",
                TENANT, "step3CorruptService", "{not json",
                Timestamp.from(Instant.now()));
        try {
            assertThat(definitions.exists(TENANT, "step3ExistsService")).isTrue();
            // No tenantOrDefault: other/blank/null tenants match nothing,
            // even though a definition exists under TENANT and the seed
            // exists under the default tenant.
            assertThat(definitions.exists(OTHER_TENANT, "step3ExistsService")).isFalse();
            assertThat(definitions.exists(" ", "step3ExistsService")).isFalse();
            assertThat(definitions.exists(null, "step3ExistsService")).isFalse();
            assertThat(definitions.exists(" ", "customerService")).isFalse();
            assertThat(definitions.exists(null, "customerService")).isFalse();
            // Corrupt stored JSON still counts as existing (row check only).
            assertThat(definitions.exists(TENANT, "step3CorruptService")).isTrue();
            assertThat(definitions.exists(OTHER_TENANT, "step3CorruptService")).isFalse();
            assertThat(definitions.exists(TENANT, "step3NoSuchService")).isFalse();
        } finally {
            definitions.delete(TENANT, "step3ExistsService");
            jdbc.update("delete from sr_service_definition"
                    + " where tenant_id = ? and service_key = ?",
                    TENANT, "step3CorruptService");
        }
    }

    @Test
    void validatorWarningFollowsServiceExistence() throws Exception {
        JsonNode content = mapper.readTree("{\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\"},"
                + "{\"id\":\"t1\",\"type\":\"serviceTask\","
                + "\"serviceKey\":\"step3ExistsService\"},"
                + "{\"id\":\"end\",\"type\":\"endEvent\"}],\"edges\":[]}");

        ServiceReferencePort missing = mock(ServiceReferencePort.class);
        when(missing.exists(TENANT, "step3ExistsService")).thenReturn(false);
        var problems = new BpmnValidator(new XmlInspector(), null, null, missing, null)
                .validateProblems(TENANT, "step3Process", content, null);
        assertThat(problems).anyMatch(p ->
                ProblemIds.BPMN_SERVICE_REFERENCE_NOT_FOUND.equals(p.id()));

        ServiceReferencePort present = mock(ServiceReferencePort.class);
        when(present.exists(TENANT, "step3ExistsService")).thenReturn(true);
        problems = new BpmnValidator(new XmlInspector(), null, null, present, null)
                .validateProblems(TENANT, "step3Process", content, null);
        assertThat(problems).noneMatch(p ->
                ProblemIds.BPMN_SERVICE_REFERENCE_NOT_FOUND.equals(p.id()));

        // Structural-only validation (no directory wired) skips the check.
        problems = new BpmnValidator(new XmlInspector())
                .validateProblems(TENANT, "step3Process", content, null);
        assertThat(problems).noneMatch(p ->
                ProblemIds.BPMN_SERVICE_REFERENCE_NOT_FOUND.equals(p.id()));
    }

    @Test
    void executionLogTenantIsolationAndJsonShape() throws Exception {
        Instant base = Instant.now();
        insertLog(LOG_TENANT, "SUCCESS", null, "REST ping", base);
        insertLog(LOG_TENANT, "ERROR", "SECRET_NOT_FOUND",
                "No secret configured for reference secret://step3-missing",
                base.plusSeconds(1));
        insertLog(OTHER_TENANT, "SUCCESS", null, "REST ping", base.plusSeconds(2));
        try {
            var recent = executionLog.recent(LOG_TENANT).stream()
                    .filter(e -> "step3LogService".equals(e.serviceKey()))
                    .toList();
            assertThat(recent).hasSize(2);
            assertThat(recent.get(0).status()).isEqualTo("ERROR");
            assertThat(recent.get(0).errorCode()).isEqualTo("SECRET_NOT_FOUND");
            assertThat(recent.get(0).summary()).doesNotContain(SECRET_VALUE);
            assertThat(recent.get(1).status()).isEqualTo("SUCCESS");
            assertThat(recent.get(1).errorCode()).isNull();
            assertThat(executionLog.recent(OTHER_TENANT))
                    .allMatch(e -> OTHER_TENANT.equals(e.tenantId()));
            assertThat(executionLog.recent(" ")).isEmpty();
            assertThat(executionLog.metrics(LOG_TENANT))
                    .containsEntry("success", 1L).containsEntry("error", 1L);
            assertThat(executionLog.metrics(OTHER_TENANT))
                    .containsEntry("success", 1L).containsEntry("error", 0L);

            String body = mockMvc.perform(get("/api/service-registry/logs")
                            .header("X-User", "olivia").header("X-Tenant", LOG_TENANT)
                            .header("X-Groups", "access-design"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain(SECRET_VALUE).doesNotContain(OTHER_TENANT);
            JsonNode rows = mapper.readTree(body);
            Set<String> expectedFields = new TreeSet<>(Set.of(
                    "id", "tenantId", "serviceKey", "operationKey",
                    "definitionVersion", "status", "errorCode", "durationMs",
                    "summary", "createdAt"));
            int matched = 0;
            boolean sawSuccessNullErrorCode = false;
            boolean sawSecretError = false;
            for (JsonNode row : rows) {
                if (!"step3LogService".equals(row.path("serviceKey").asText())) {
                    continue;
                }
                matched++;
                Set<String> fields = new TreeSet<>();
                row.properties().forEach(e -> fields.add(e.getKey()));
                assertThat(fields).isEqualTo(expectedFields);
                assertThat(row.path("tenantId").asText()).isEqualTo(LOG_TENANT);
                assertThat(row.path("createdAt").isTextual()).isTrue();
                if ("SUCCESS".equals(row.path("status").asText())) {
                    assertThat(row.has("errorCode")).isTrue();
                    assertThat(row.get("errorCode").isNull()).isTrue();
                    sawSuccessNullErrorCode = true;
                }
                if ("SECRET_NOT_FOUND".equals(row.path("errorCode").asText())) {
                    sawSecretError = true;
                }
            }
            assertThat(matched).isEqualTo(2);
            assertThat(sawSuccessNullErrorCode).isTrue();
            assertThat(sawSecretError).isTrue();

            String metrics = mockMvc.perform(get("/api/service-registry/metrics")
                            .header("X-User", "olivia").header("X-Tenant", LOG_TENANT)
                            .header("X-Groups", "access-design"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode metricsJson = mapper.readTree(metrics);
            assertThat(metricsJson.path("success").asLong()).isEqualTo(1L);
            assertThat(metricsJson.path("error").asLong()).isEqualTo(1L);
        } finally {
            jdbc.update("delete from sr_execution_log where service_key = ?",
                    "step3LogService");
        }
    }

    private void insertLog(String tenant, String status, String errorCode,
                           String summary, Instant createdAt) {
        jdbc.update("insert into sr_execution_log"
                        + " (tenant_id, service_key, operation_key, definition_version,"
                        + " status, error_code, duration_ms, summary, created_at)"
                        + " values (?, 'step3LogService', 'ping', 1, ?, ?, 3, ?, ?)",
                tenant, status, errorCode, summary, Timestamp.from(createdAt));
    }
}
