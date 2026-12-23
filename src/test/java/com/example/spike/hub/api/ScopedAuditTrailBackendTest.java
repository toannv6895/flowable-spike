package com.example.spike.hub.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import com.example.spike.audit.infrastructure.AuditOutboxRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.application.UnifiedAuditService;

/**
 * Scoped business audit core: builder write + audit-trail read
 * (filter type/subType, payload opt-in + redaction, type-info,
 * paging/sort), tenant isolation 404, case.audittrail.view matrix
 * 403, custom-scope REST write/read gates, outbox scope/correlation
 * fields, and central search scope filters (PostgreSQL fallback).
 */
@SpringBootTest
class ScopedAuditTrailBackendTest {

    private static final String WORK = "access-forms";
    private static final String ADMIN = "access-forms,access-hub";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write";

    @Autowired WebApplicationContext context;
    @Autowired UnifiedAuditService audit;
    @Autowired AuditOutboxRepository outboxRepository;
    @Autowired CmmnRepositoryService cmmnRepositoryService;
    @Autowired CmmnRuntimeService cmmnRuntimeService;

    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "sat-" + System.nanoTime();
    private final String otherTenant = "sat-other-" + System.nanoTime();
    private final String suffix = String.valueOf(
            Math.abs(System.nanoTime() % 100000000));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void scopedWriteReadFilterPayloadTypeInfoPaging() throws Exception {
        String caseId = startCase(Map.of("customerName", "Trail Case"));
        Long first = audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId(tenant).scopeType("cmmn").scopeId(caseId)
                .subScopeId("task-1").scopeDefinitionId("satCase" + suffix)
                .type("approval").subType("approved")
                .content("Approved by alice")
                .creationType("user").creatorId("alice")
                .payload(Map.of("amount", 100,
                        "apiKey", "sk-live-should-not-leak",
                        "note", "token=abc123"))
                .correlationId("corr-" + suffix));
        audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId(tenant).scopeType("cmmn").scopeId(caseId)
                .type("approval-chain").subType("finalized")
                .content("Chain finalized"));
        audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId(tenant).scopeType("cmmn").scopeId(caseId)
                .type("content").subType("finalized")
                .content("Document finalized"));
        assertThat(first).isNotNull();

        // Outbox document carries scope/correlation, never the secret.
        var outbox = outboxRepository.findByAuditId(first).orElseThrow();
        assertThat(outbox.getPayloadJson())
                .contains("\"scope_type\":\"cmmn\"")
                .contains("\"scope_id\":\"" + caseId + "\"")
                .contains("\"sub_scope_id\":\"task-1\"")
                .contains("\"audit_type\":\"approval\"")
                .contains("\"sub_type\":\"approved\"")
                .contains("\"correlation_id\":\"corr-" + suffix + "\"")
                .doesNotContain("sk-live-should-not-leak");

        JsonNode trail = ok(get("/api/work/audit-trail")
                .param("scopeType", "cmmn").param("scopeId", caseId),
                "alice", WORK, tenant);
        // 2 lifecycle entries (case/task created) + 3 written here.
        assertThat(trail.path("total").asLong()).isEqualTo(5);
        JsonNode entry = trail.path("items").get(2);
        assertThat(entry.path("id").asText()).isEqualTo("AUD-" + first);
        assertThat(entry.path("type").asText()).isEqualTo("approval");
        assertThat(entry.path("subType").asText()).isEqualTo("approved");
        assertThat(entry.path("creationType").asText()).isEqualTo("user");
        assertThat(entry.path("creatorId").asText()).isEqualTo("alice");
        assertThat(entry.path("correlationId").asText())
                .isEqualTo("corr-" + suffix);
        assertThat(entry.has("payload")).isFalse();
        assertThat(trail.path("items").get(3).path("creationType")
                .asText()).isEqualTo("system");
        assertThat(trail.path("items").get(3).path("creatorId").isNull())
                .isTrue();

        // Payload only on request, redacted at write time.
        JsonNode withPayload = ok(get("/api/work/audit-trail")
                .param("scopeType", "cmmn").param("scopeId", caseId)
                .param("includePayload", "true")
                .param("type", "approval"),
                "alice", WORK, tenant);
        assertThat(withPayload.path("total").asLong()).isEqualTo(1);
        JsonNode payload = withPayload.path("items").get(0).path("payload");
        assertThat(payload.path("amount").asInt()).isEqualTo(100);
        assertThat(payload.path("apiKey").asText()).isEqualTo("[redacted]");
        assertThat(payload.path("note").asText())
                .isEqualTo("token=[redacted]");
        assertThat(withPayload.toString())
                .doesNotContain("sk-live-should-not-leak")
                .doesNotContain("abc123");

        // subType filter, desc sort, paging.
        JsonNode finalized = ok(get("/api/work/audit-trail")
                .param("scopeType", "cmmn").param("scopeId", caseId)
                .param("subType", "finalized")
                .param("sort", "creationTime,desc"),
                "alice", WORK, tenant);
        assertThat(finalized.path("total").asLong()).isEqualTo(2);
        assertThat(finalized.path("items").get(0).path("type").asText())
                .isEqualTo("content");
        JsonNode page = ok(get("/api/work/audit-trail")
                .param("scopeType", "cmmn").param("scopeId", caseId)
                .param("page", "1").param("size", "2"),
                "alice", WORK, tenant);
        assertThat(page.path("total").asLong()).isEqualTo(5);
        assertThat(page.path("items").size()).isEqualTo(2);
        assertThat(page.path("page").asInt()).isEqualTo(1);

        JsonNode typeInfo = ok(get("/api/work/audit-trail-type-info")
                .param("scopeType", "cmmn").param("scopeId", caseId),
                "alice", WORK, tenant);
        // case + task lifecycle types plus the 3 written types.
        assertThat(typeInfo.path("types").size()).isEqualTo(5);
        assertThat(typeInfo.path("types").get(0).path("type").asText())
                .isEqualTo("approval");
        assertThat(typeInfo.path("types").get(0).path("subTypes").get(0)
                .asText()).isEqualTo("approved");
        assertThat(typeInfo.path("types").get(0).path("count").asLong())
                .isEqualTo(1);

        // Central search scope filters (PostgreSQL fallback source).
        JsonNode search = ok(get("/api/audit/search")
                .param("scopeType", "cmmn").param("scopeId", caseId)
                .param("auditType", "approval"),
                "operator", ADMIN, tenant);
        assertThat(search.path("items").size()).isEqualTo(1);
        assertThat(search.path("items").get(0).path("scopeType").asText())
                .isEqualTo("cmmn");
        assertThat(search.path("items").get(0).path("correlationId")
                .asText()).isEqualTo("corr-" + suffix);
    }

    @Test
    void tenantIsolationAndAudittrailViewPermission() throws Exception {
        String policyKey = "satPolicy" + suffix;
        ok(put("/api/platform-api/security-models/" + policyKey),
                "olivia", DESIGNER, tenant,
                "{\"name\":\"SAT Policy\",\"permissionMappings\":["
                        + matrixEntry("case.audittrail.view",
                                true, false, false, false, false)
                        + "]}");
        String caseId = startCase(Map.of("owner", "alice",
                "securityPolicyKey", policyKey));
        audit.recordScoped(AuditTrail.scopedBuilder()
                .tenantId(tenant).scopeType("cmmn").scopeId(caseId)
                .type("approval").subType("approved")
                .content("Owner only trail"));

        // Owner holds case.audittrail.view; outsider does not.
        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeType", "cmmn")
                        .param("scopeId", caseId),
                "alice", WORK, tenant))
                .andExpect(status().isOk())
                // 2 lifecycle entries + the 1 written here.
                .andExpect(jsonPath("$.total").value(3));
        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeType", "cmmn")
                        .param("scopeId", caseId),
                "outsider", WORK, tenant))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("auditTrailForbidden"));
        mvc.perform(as(get("/api/work/audit-trail-type-info")
                        .param("scopeType", "cmmn")
                        .param("scopeId", caseId),
                "outsider", WORK, tenant))
                .andExpect(status().isForbidden());

        // Other tenant and unknown scope: 404, no existence leak.
        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeType", "cmmn")
                        .param("scopeId", caseId),
                "alice", WORK, otherTenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("auditTrailScopeNotFound"));
        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeType", "cmmn")
                        .param("scopeId", "no-such-case"),
                "alice", WORK, tenant))
                .andExpect(status().isNotFound());
        // Missing scope params: 400.
        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeId", caseId),
                "alice", WORK, tenant))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("auditTrailInvalid"));
    }

    @Test
    void customScopeRestWriteReadAndValidation() throws Exception {
        String scopeId = "order-" + suffix;
        // Ordinary Work user cannot write or read a custom scope.
        mvc.perform(as(post("/api/work/audit-trail"), "alice", WORK, tenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scopeType\":\"order\",\"scopeId\":\""
                                + scopeId + "\",\"type\":\"shipped\"}"))
                .andExpect(status().isForbidden());

        // Admin writes; body tenantId is ignored (tenant from context).
        JsonNode created = created(as(post("/api/work/audit-trail"),
                "operator", ADMIN, tenant)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"scopeType\":\"order\",\"scopeId\":\""
                        + scopeId + "\",\"type\":\"shipped\","
                        + "\"subType\":\"express\",\"content\":\"Shipped\","
                        + "\"creationType\":\"user\","
                        + "\"tenantId\":\"" + otherTenant + "\","
                        + "\"payload\":{\"carrier\":\"DHL\","
                        + "\"password\":\"hunter2\"},"
                        + "\"correlationId\":\"corr-order-" + suffix
                        + "\"}"));
        assertThat(created.path("id").asText()).startsWith("AUD-");
        assertThat(created.path("creatorId").asText())
                .isEqualTo("operator");
        assertThat(created.path("payload").path("password").asText())
                .isEqualTo("[redacted]");
        assertThat(created.toString()).doesNotContain("hunter2");

        JsonNode trail = ok(get("/api/work/audit-trail")
                .param("scopeType", "order").param("scopeId", scopeId)
                .param("includePayload", "true"),
                "operator", ADMIN, tenant);
        assertThat(trail.path("total").asLong()).isEqualTo(1);
        assertThat(trail.path("items").get(0).path("payload")
                .path("carrier").asText()).isEqualTo("DHL");
        // Same scope from the other tenant: 404 even for its admin.
        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeType", "order")
                        .param("scopeId", scopeId),
                "operator", ADMIN, otherTenant))
                .andExpect(status().isNotFound());
        mvc.perform(as(get("/api/work/audit-trail")
                        .param("scopeType", "order")
                        .param("scopeId", scopeId),
                "alice", WORK, tenant))
                .andExpect(status().isForbidden());

        // Validation: missing type, non-object payload, bad creationType.
        for (String bad : new String[] {
                "{\"scopeType\":\"order\",\"scopeId\":\"x\"}",
                "{\"scopeType\":\"order\",\"scopeId\":\"x\","
                        + "\"type\":\"t\",\"payload\":[1]}",
                "{\"scopeType\":\"order\",\"scopeId\":\"x\","
                        + "\"type\":\"t\",\"creationType\":\"robot\"}"}) {
            mvc.perform(as(post("/api/work/audit-trail"),
                            "operator", ADMIN, tenant)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode")
                            .value("auditTrailInvalid"));
        }
    }

    @Test
    void plainRecordWithCorrelationStillWorks() {
        Long plain = audit.record(tenant, AuditDefaults.CONFIG,
                "sat.plain", "alice", "audit", null,
                AuditDefaults.SUCCESS, "plain row");
        assertThat(plain).isNotNull();
        Long correlated = audit.record(AuditTrail.AuditEvent
                .system(tenant, AuditDefaults.CONFIG, "sat.corr",
                        "audit", null, AuditDefaults.SUCCESS, "corr row")
                .withCorrelationId("corr-plain-" + suffix));
        assertThat(correlated).isNotNull();
        assertThat(outboxRepository.findByAuditId(correlated)
                .orElseThrow().getPayloadJson())
                .contains("\"correlation_id\":\"corr-plain-" + suffix
                        + "\"");
        assertThat(outboxRepository.findByAuditId(plain).orElseThrow()
                .getPayloadJson()).doesNotContain("correlation_id");
    }

    /**
     * Agent audit core: recordAgent writes type=agent with the
     * invocation/exchange/knowledge subTypes into the scoped trail
     * (readable + type-info), rejects unknown subTypes. The agent
     * runtime itself is deferred (no FACP/agent surface locally).
     */
    @Test
    void agentAuditWriteReadThroughTrail() {
        String scopeId = "agent-case-" + suffix;
        Long id = audit.recordAgent(tenant, "cmmn", scopeId, "task-1",
                AuditDefaults.AGENT_INVOCATION, "Agent invoked",
                "alice", Map.of("agent", "loan-agent"),
                "corr-agent-" + suffix);
        audit.recordAgent(tenant, "cmmn", scopeId, null,
                AuditDefaults.AGENT_EXCHANGE, "Exchange completed",
                null, null, null);
        audit.recordAgent(tenant, "cmmn", scopeId, null,
                AuditDefaults.AGENT_KNOWLEDGE, "Knowledge retrieved",
                null, null, null);
        assertThat(id).isNotNull();

        var trail = audit.scopedTrail(tenant, "cmmn", scopeId,
                AuditDefaults.TYPE_AGENT, null, true, 0, 50, true);
        assertThat(trail.total()).isEqualTo(3);
        assertThat(trail.items()).extracting(
                        AuditTrailReader.ScopedAuditView::subType)
                .containsExactly("invocation", "exchange", "knowledge");
        assertThat(trail.items().get(0).payload())
                .containsEntry("agent", "loan-agent");
        assertThat(audit.scopedTypeInfo(tenant, "cmmn", scopeId))
                .anySatisfy(info -> {
                    assertThat(info.type()).isEqualTo("agent");
                    assertThat(info.subTypes()).containsExactlyInAnyOrder(
                            "invocation", "exchange", "knowledge");
                });
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                audit.recordAgent(tenant, "cmmn", scopeId, null,
                        "bogus", "x", null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private String startCase(Map<String, Object> variables) {
        String key = "satCase" + suffix;
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="%s">
                    <cmmn:casePlanModel id="plan" name="Plan" autoComplete="true">
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:humanTask id="main" name="Main" flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key, key);
        cmmnRepositoryService.createDeployment().tenantId(tenant)
                .addString(key + ".cmmn", xml).deploy();
        var builder = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(key).tenantId(tenant);
        variables.forEach(builder::variable);
        return builder.start().getId();
    }

    private String matrixEntry(String key, boolean owner,
                               boolean assignee, boolean candidate,
                               boolean participant, boolean watcher) {
        return """
                {"key":"%s","definition":{"label":"%s",
                 "permissionValues":{"owner":%s,"assignee":%s,
                  "candidate":%s,"participant":%s,"watcher":%s}}}
                """.formatted(key, key, owner, assignee, candidate,
                participant, watcher);
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String user,
            String groups, String tenantId) {
        return builder.header("X-User", user)
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String user, String groups, String tenantId)
            throws Exception {
        return ok(builder, user, groups, tenantId, null);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
                        String user, String groups, String tenantId,
                        String body) throws Exception {
        var request = as(builder, user, groups, tenantId);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        String content = mvc.perform(request)
                .andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        return content.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(content);
    }

    private JsonNode created(
            AbstractMockHttpServletRequestBuilder request)
            throws Exception {
        String content = mvc.perform(request)
                .andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString();
        return mapper.readTree(content);
    }
}
