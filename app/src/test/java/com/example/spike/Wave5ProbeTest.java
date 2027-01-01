package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.example.spike.decisionservice.application.DecisionServiceDefinitionService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Wave-5 adversarial probe (model-types + app-package), assurance lane.
 * Assertions encode the oracle (dossiers MT/AP + section 7 invariants);
 * a failure is a candidate finding, not a test bug by default.
 */
@SpringBootTest
class Wave5ProbeTest {

    private static final String ADMIN = "access-modeling-write,access-forms,access-design";
    private static final String READER = "access-design,access-forms";
    private static final String VIEWER = "viewers";

    @Autowired private WebApplicationContext context;
    @Autowired private DecisionServiceDefinitionService decisionServices;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String user, String tenant, String groups) {
        return builder.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", groups);
    }

    private String tenant(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private MvcResult call(AbstractMockHttpServletRequestBuilder builder,
            String user, String tenant, String groups, String body)
            throws Exception {
        var request = as(builder, user, tenant, groups);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return mvc.perform(request).andReturn();
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String body) throws Exception {
        MvcResult result = call(builder, "admin", tenant, ADMIN, body);
        assertThat(result.getResponse().getStatus())
                .as("body=%s", result.getResponse().getContentAsString())
                .isEqualTo(200);
        String text = result.getResponse().getContentAsString();
        return text.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(text);
    }

    private int statusOf(AbstractMockHttpServletRequestBuilder builder,
            String user, String tenant, String groups, String body)
            throws Exception {
        return call(builder, user, tenant, groups, body)
                .getResponse().getStatus();
    }

    /** Workspace ws + app appOne + page pageOne registered in the app. */
    private String fixture(String prefix) throws Exception {
        String tenant = tenant(prefix);
        ok(post("/api/design/workspaces"), tenant,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        ok(post("/api/pages"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"pageOne\",\"components\":"
                        + "[{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\","
                        + "\"datasource\":{\"type\":\"static\",\"options\":"
                        + "[{\"name\":\"row-a\"}]},\"columns\":[{\"field\":"
                        + "\"name\",\"label\":\"Name\"}]}]}");
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"Page One\",\"type\":\"page\","
                        + "\"expectedVersion\":1,"
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"pageOne\"}");
        return tenant;
    }

    private JsonNode deploy(String tenant) throws Exception {
        return ok(post("/api/design/apps/appOne/package/deploy"), tenant,
                "{\"workspaceKey\":\"ws\"}");
    }

    private java.util.List<JsonNode> packageAudit(String tenant)
            throws Exception {
        MvcResult result = call(
                get("/api/audit/search?category=CONFIG&size=100"),
                "admin", tenant, ADMIN + ",access-hub", null);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode items = mapper.readTree(
                result.getResponse().getContentAsString()).path("items");
        java.util.List<JsonNode> pkg = new java.util.ArrayList<>();
        for (JsonNode item : items) {
            if (item.path("action").asText().startsWith("app-package.")) {
                pkg.add(item);
            }
        }
        return pkg;
    }

    private static String actorOf(JsonNode item) {
        return item.hasNonNull("actorId") ? item.path("actorId").asText()
                : item.path("actor").asText();
    }

    // AP-5: tenant + permission fail-closed on every package verb.
    @Test
    void apTenantAndPermissionFailClosed() throws Exception {
        String tenant = fixture("army-app-tenant");
        String other = tenant("army-app-other");
        deploy(tenant);

        assertThat(statusOf(post("/api/design/apps/appOne/package/deploy"),
                "admin", other, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(404);
        assertThat(statusOf(get("/api/design/apps/appOne/package/status"),
                "admin", other, ADMIN, null)).isEqualTo(404);
        assertThat(statusOf(get("/api/design/apps/appOne/package/versions"),
                "admin", other, ADMIN, null)).isEqualTo(404);
        assertThat(statusOf(post("/api/design/apps/appOne/package/rollback"),
                "admin", other, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(404);

        // No design-write group: deploy/rollback forbidden, no effect.
        assertThat(statusOf(post("/api/design/apps/appOne/package/deploy"),
                "vic", tenant, VIEWER, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(403);
        assertThat(statusOf(post("/api/design/apps/appOne/package/rollback"),
                "vic", tenant, VIEWER, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(403);
        JsonNode versions = ok(
                get("/api/design/apps/appOne/package/versions"), tenant, null);
        assertThat(versions.size()).isEqualTo(1);
    }

    // AP-9/AP-3: empty app, rollback guards.
    @Test
    void apEmptyAndRollbackGuards() throws Exception {
        String tenant = tenant("army-app-empty");
        ok(post("/api/design/workspaces"), tenant,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        assertThat(statusOf(post("/api/design/apps/appOne/package/deploy"),
                "admin", tenant, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(422);
        assertThat(statusOf(post("/api/design/apps/appOne/package/rollback"),
                "admin", tenant, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(404);
        JsonNode status = ok(
                get("/api/design/apps/appOne/package/status"), tenant, null);
        assertThat(status.path("status").asText()).isEqualTo("NOT_DEPLOYED");

        String tenant2 = fixture("army-app-one");
        deploy(tenant2);
        // Only one version: rollback has no previous -> 409, state intact.
        assertThat(statusOf(post("/api/design/apps/appOne/package/rollback"),
                "admin", tenant2, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(409);
        JsonNode status2 = ok(
                get("/api/design/apps/appOne/package/status"), tenant2, null);
        assertThat(status2.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(status2.path("version").asInt()).isEqualTo(1);
    }

    // AP-1/AP-3/AP-4: failed deploy reports FAILED, nothing half-deployed,
    // and rollback must not target a FAILED package version.
    @Test
    void apFailedDeployAndRollbackToFailedRejected() throws Exception {
        String tenant = fixture("army-app-fail");
        JsonNode v1 = deploy(tenant);
        assertThat(v1.path("status").asText()).isEqualTo("DEPLOYED");

        // Register a model whose definition does not exist: snapshot fails.
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"ghostPage\",\"name\":\"Ghost\",\"type\":\"page\","
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"ghostPage\"}");
        JsonNode v2 = deploy(tenant);
        assertThat(v2.path("status").asText())
                .as("deploy with missing definition must not report DEPLOYED")
                .isNotEqualTo("DEPLOYED");
        int failedVersion = v2.path("version").asInt();

        JsonNode status = ok(
                get("/api/design/apps/appOne/package/status"), tenant, null);
        assertThat(status.path("status").asText()).isNotEqualTo("DEPLOYED");

        // Rollback explicitly to the FAILED version must be rejected
        // 409: a failed package was never the deployed truth, and the
        // rejection leaves versions + runtime untouched (R3 audit for
        // the rejected attempt is asserted in the audit test).
        int versionsBefore = ok(
                get("/api/design/apps/appOne/package/versions"), tenant, null)
                .size();
        int rollbackStatus = statusOf(
                post("/api/design/apps/appOne/package/rollback"),
                "admin", tenant, ADMIN,
                "{\"workspaceKey\":\"ws\",\"version\":" + failedVersion + "}");
        assertThat(rollbackStatus)
                .as("rollback to FAILED package version %s", failedVersion)
                .isEqualTo(409);
        assertThat(ok(get("/api/design/apps/appOne/package/versions"),
                tenant, null).size()).isEqualTo(versionsBefore);

        // R2: sole DEPLOYED v1 + latest FAILED: default rollback is the
        // recovery path and must restore v1 (same oracle as explicit
        // rollback to v1), never 409 while explicit succeeds.
        JsonNode restored = ok(
                post("/api/design/apps/appOne/package/rollback"), tenant,
                "{\"workspaceKey\":\"ws\"}");
        assertThat(restored.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(restored.path("sourceVersion").asInt()).isEqualTo(1);

        // R1: explicit rollback to the current DEPLOYED version (the
        // restore just stored) is a no-op and must be rejected 409,
        // creating no new version.
        int current = restored.path("version").asInt();
        int countBefore = ok(
                get("/api/design/apps/appOne/package/versions"), tenant, null)
                .size();
        assertThat(statusOf(post("/api/design/apps/appOne/package/rollback"),
                "admin", tenant, ADMIN,
                "{\"workspaceKey\":\"ws\",\"version\":" + current + "}"))
                .as("rollback to current DEPLOYED v%s is a no-op", current)
                .isEqualTo(409);
        assertThat(ok(get("/api/design/apps/appOne/package/versions"),
                tenant, null).size()).isEqualTo(countBefore);
    }

    // AP-3/AP-4: deploy v1, change workspace-app url, deploy v2, rollback
    // restores v1 mounting; versions/status agree with runtime.
    @Test
    void apDeployRollbackRoundTrip() throws Exception {
        String tenant = fixture("army-app-round");
        String config = "{\"enabled\":true,\"urlSegment\":\"%s\","
                + "\"icon\":\"appstore\",\"theme\":\"default\",\"order\":10,"
                + "\"pages\":[{\"pageKey\":\"pageOne\",\"urlSegment\":\"one\","
                + "\"order\":10}]}";
        ok(put("/api/design/apps/appOne/workspace-app"), tenant,
                config.formatted("first-url"));
        deploy(tenant);
        ok(put("/api/design/apps/appOne/workspace-app"), tenant,
                config.formatted("second-url"));
        JsonNode v2 = deploy(tenant);
        assertThat(v2.path("version").asInt()).isEqualTo(2);

        JsonNode rolled = ok(post("/api/design/apps/appOne/package/rollback"),
                tenant, "{\"workspaceKey\":\"ws\"}");
        assertThat(rolled.path("sourceVersion").asInt()).isEqualTo(1);
        JsonNode appConfig = ok(
                get("/api/design/apps/appOne/workspace-app"), tenant, null);
        assertThat(appConfig.path("urlSegment").asText())
                .isEqualTo("first-url");
        JsonNode versions = ok(
                get("/api/design/apps/appOne/package/versions"), tenant, null);
        assertThat(versions.size()).isEqualTo(3);
        // Double rollback toggles to the previous DEPLOYED truth (v2)
        // and restores its mounting: exact oracle, no loose accept.
        JsonNode again = ok(post("/api/design/apps/appOne/package/rollback"),
                tenant, "{\"workspaceKey\":\"ws\"}");
        assertThat(again.path("sourceVersion").asInt()).isEqualTo(2);
        assertThat(ok(get("/api/design/apps/appOne/workspace-app"), tenant,
                null).path("urlSegment").asText()).isEqualTo("second-url");
    }

    // MT-1: unknown model type rejected consistently, no orphan model.
    @Test
    void mtUnknownTypeRejected() throws Exception {
        String tenant = tenant("army-mt-type");
        ok(post("/api/design/workspaces"), tenant,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        int code = statusOf(post("/api/design/models"), "admin", tenant,
                ADMIN, "{\"key\":\"bogus\",\"name\":\"Bogus\","
                        + "\"type\":\"not-a-type\",\"workspaceKey\":\"ws\","
                        + "\"appKey\":\"appOne\",\"refKey\":\"bogus\"}");
        assertThat(code).isIn(400, 422);
        JsonNode models = ok(get("/api/design/models"), tenant, null);
        assertThat(models.toString()).doesNotContain("bogus");
    }

    // MT-5/MT-7: sequence next tenant isolation + write gate.
    @Test
    void mtSequenceTenantAndPermission() throws Exception {
        String tenant = tenant("army-mt-seq");
        String other = tenant("army-mt-seq-other");
        ok(post("/api/design/sequences"), tenant,
                "{\"key\":\"armySeq\",\"startValue\":1,\"incrementBy\":1,"
                        + "\"max\":100,\"cycle\":false,"
                        + "\"format\":{\"digits\":3,\"prefix\":\"A-\"}}");
        JsonNode next = ok(post("/api/design/sequences/armySeq/next"),
                tenant, "{}");
        assertThat(next.path("formattedValue").asText()).isEqualTo("A-001");
        assertThat(statusOf(post("/api/design/sequences/armySeq/next"),
                "admin", other, ADMIN, "{}")).isEqualTo(404);
        assertThat(statusOf(post("/api/design/sequences"),
                "vic", tenant, VIEWER,
                "{\"key\":\"nope\",\"startValue\":1}")).isEqualTo(403);
        // Counter did not move for the other tenant attempt.
        JsonNode next2 = ok(post("/api/design/sequences/armySeq/next"),
                tenant, "{}");
        assertThat(next2.path("formattedValue").asText()).isEqualTo("A-002");
    }

    // MT-6: security evaluate fail-closed for unknown policy / other tenant.
    @Test
    void mtSecurityEvaluateFailClosed() throws Exception {
        String tenant = tenant("army-mt-sec");
        int code = statusOf(post("/api/design/security-policies/evaluate"),
                "admin", tenant, ADMIN,
                "{\"policyKey\":\"ghost-policy\",\"user\":\"vic\","
                        + "\"permission\":\"access-design\"}");
        assertThat(code)
                .as("evaluate unknown policy must fail closed, not allow")
                .isIn(400, 403, 404, 422);
    }

    // EXP-W5-1: package containing a decisionService deploys (snapshot
    // redeploy must not demand editor expectedVersion).
    @Test
    void expDecisionServiceInPackageDeploys() throws Exception {
        String tenant = fixture("army-exp-ds");
        String dmnXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\""
                + " id=\"defs-armyDecision\" name=\"armyDecision\""
                + " namespace=\"http://example/armyDecision\">"
                + "<decision id=\"armyDecision\" name=\"armyDecision\">"
                + "<decisionTable id=\"t\" hitPolicy=\"FIRST\">"
                + "<input id=\"in\" label=\"Salary\"><inputExpression"
                + " id=\"ie\" typeRef=\"number\"><text>salary</text>"
                + "</inputExpression></input>"
                + "<output id=\"out\" label=\"Score\" name=\"score\""
                + " typeRef=\"number\"/>"
                + "<rule id=\"r1\"><inputEntry id=\"e1\"><text>-</text>"
                + "</inputEntry><outputEntry id=\"o1\"><text>10</text>"
                + "</outputEntry></rule></decisionTable></decision>"
                + "</definitions>";
        ok(post("/api/modeling/definitions"), tenant,
                "{\"type\":\"dmn\",\"key\":\"armyDecision\","
                        + "\"name\":\"armyDecision\",\"content\":{},"
                        + "\"xml\":" + mapper.writeValueAsString(dmnXml)
                        + "}");
        ok(put("/api/platform-api/decision-service-models/armySvc"), tenant,
                "{\"name\":\"Army Svc\",\"outputDecisions\":[{"
                        + "\"decisionKey\":\"armyDecision\","
                        + "\"inputMappings\":[],\"outputMappings\":[]}],"
                        + "\"encapsulatedDecisions\":[]}");
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"armySvc\",\"name\":\"Army Svc\","
                        + "\"type\":\"decisionService\","
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"armySvc\"}");
        String cmmnXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/CMMN/20151109/MODEL\""
                + " xmlns:flowable=\"http://flowable.org/cmmn\""
                + " targetNamespace=\"http://example.com/spike\">"
                + "<case id=\"armyCase\" name=\"Army Case\"><casePlanModel"
                + " id=\"plan\" name=\"Plan\"><planItem id=\"pi1\""
                + " definitionRef=\"reviewLoan\"/><humanTask id=\"reviewLoan\""
                + " name=\"Review loan\" flowable:assignee=\"admin\"/>"
                + "</casePlanModel></case></definitions>";
        ok(post("/api/modeling/definitions"), tenant,
                "{\"type\":\"cmmn\",\"key\":\"armyCase\","
                        + "\"name\":\"Army Case\",\"content\":{\"nodes\":[{\"id\":\"reviewLoan\",\"type\":\"humanTask\",\"label\":\"Review loan\",\"props\":{\"assignee\":\"admin\"}}],\"edges\":[],\"sentries\":[]},"
                        + "\"xml\":" + mapper.writeValueAsString(cmmnXml) + "}");
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"armyCase\",\"name\":\"Army Case\","
                        + "\"type\":\"cmmn\",\"expectedVersion\":1,"
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"armyCase\"}");
        int svcBefore = ok(get(
                "/api/platform-api/decision-service-models/armySvc"),
                tenant, null).path("version").asInt();
        JsonNode deployed = deploy(tenant);
        assertThat(deployed.path("status").asText()).isEqualTo("DEPLOYED");
        // EXP-W5-4: frontend contract field present.
        assertThat(deployed.path("packageVersion").asInt())
                .isEqualTo(deployed.path("version").asInt());
        // Case in the same package really starts after deploy.
        JsonNode started = ok(post(
                "/api/modeling/definitions/cmmn/armyCase/start"), tenant,
                "{}");
        assertThat(started.path("caseInstanceId").asText()).isNotBlank();
        int svcAfterFirst = ok(get(
                "/api/platform-api/decision-service-models/armySvc"),
                tenant, null).path("version").asInt();
        assertThat(svcAfterFirst).isEqualTo(svcBefore + 1);
        // GF-6: redeploy identical content is an idempotent replay,
        // no new package/decisionService version.
        JsonNode again = deploy(tenant);
        assertThat(again.path("status").asText()).isEqualTo("DEPLOYED");
        assertThat(again.path("idempotent").asBoolean()).isTrue();
        assertThat(ok(get("/api/platform-api/decision-service-models/armySvc"),
                tenant, null).path("version").asInt())
                .isEqualTo(svcAfterFirst);
        JsonNode status = ok(
                get("/api/design/apps/appOne/package/status"), tenant, null);
        assertThat(status.path("packageVersion").asInt())
                .isEqualTo(status.path("version").asInt());
    }

    // EXP-W5-2: model moved to another app leaves the old app package.
    @Test
    void expMovedModelLeavesOldAppPackage() throws Exception {
        String tenant = fixture("army-exp-move");
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appTwo\",\"name\":\"App Two\","
                        + "\"workspaceKey\":\"ws\"}");
        deploy(tenant);
        // Move pageOne registry row to appTwo (new registry version).
        JsonNode model = ok(get("/api/design/models/pageOne"), tenant, null);
        int version = model.path("version").asInt();
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"Page One\","
                        + "\"type\":\"page\",\"expectedVersion\":" + version
                        + ",\"workspaceKey\":\"ws\",\"appKey\":\"appTwo\","
                        + "\"refKey\":\"pageOne\"}");
        // Old app now has no models: deploy is the empty-package 422,
        // not a redeploy of the moved model.
        assertThat(statusOf(post("/api/design/apps/appOne/package/deploy"),
                "admin", tenant, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(422);
        // Destination app deploy really contains the moved model.
        JsonNode dest = ok(post("/api/design/apps/appTwo/package/deploy"),
                tenant, "{\"workspaceKey\":\"ws\"}");
        assertThat(dest.path("status").asText()).isEqualTo("DEPLOYED");
        java.util.List<String> keys = new java.util.ArrayList<>();
        dest.path("models").forEach(m -> keys.add(m.path("key").asText()));
        assertThat(keys).containsExactly("pageOne");
    }

    // EXP-W5-3 + R3: package deploy/rollback audits success AND
    // rejected attempts, with actor/tenant/resource/outcome exact.
    @Test
    void expPackageDeployRollbackAudited() throws Exception {
        String tenant = fixture("army-exp-audit");
        deploy(tenant);
        ok(post("/api/pages"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"pageOneV2\",\"expectedVersion\":2,\"components\":"
                        + "[{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\",\"datasource\":{\"type\":\"static\",\"options\":[{\"name\":\"row-a\"}]},\"columns\":[{\"field\":\"name\",\"label\":\"Name\"}]}]}");
        deploy(tenant);
        JsonNode rolled = ok(post("/api/design/apps/appOne/package/rollback"),
                tenant, "{\"workspaceKey\":\"ws\"}");
        var pkg = packageAudit(tenant);
        assertThat(pkg).hasSize(3);
        assertThat(pkg.stream().map(i -> i.path("action").asText()).toList())
                .containsExactlyInAnyOrder("app-package.deploy",
                        "app-package.deploy", "app-package.rollback");
        for (JsonNode item : pkg) {
            assertThat(actorOf(item)).isEqualTo("admin");
            assertThat(item.path("tenantId").asText()).isEqualTo(tenant);
            assertThat(item.path("resourceId").asText()).isEqualTo("appOne");
            assertThat(item.path("outcome").asText()).isEqualTo("SUCCESS");
        }
        JsonNode rollbackAudit = pkg.stream()
                .filter(i -> i.path("action").asText()
                        .equals("app-package.rollback"))
                .findFirst().orElseThrow();
        assertThat(rollbackAudit.path("detail").asText())
                .contains("sourceVersion=1")
                .contains("version=" + rolled.path("version").asInt());

        // R3: rejected rollback (current version, R1 no-op) audits
        // FAILURE exactly once, no new package version.
        int current = rolled.path("version").asInt();
        assertThat(statusOf(post("/api/design/apps/appOne/package/rollback"),
                "admin", tenant, ADMIN,
                "{\"workspaceKey\":\"ws\",\"version\":" + current + "}"))
                .isEqualTo(409);
        pkg = packageAudit(tenant);
        assertThat(pkg).hasSize(4);
        assertThat(pkg.stream()
                .filter(i -> i.path("outcome").asText().equals("FAILURE"))
                .count()).isEqualTo(1);

        // R3: rejected empty deploy (422) audits FAILURE for that app.
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appEmpty\",\"name\":\"Empty\","
                        + "\"workspaceKey\":\"ws\"}");
        assertThat(statusOf(post("/api/design/apps/appEmpty/package/deploy"),
                "admin", tenant, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(422);
        pkg = packageAudit(tenant);
        assertThat(pkg).hasSize(5);
        assertThat(pkg.stream().anyMatch(i ->
                i.path("resourceId").asText().equals("appEmpty")
                        && i.path("action").asText()
                                .equals("app-package.deploy")
                        && i.path("outcome").asText().equals("FAILURE")))
                .isTrue();

        // Cross-tenant audit sees none of this tenant's entries.
        String other = tenant("army-exp-audit-other");
        assertThat(packageAudit(other)).isEmpty();
    }

    // R4: a deploy-phase snapshot must not silently overwrite or
    // resurrect a decisionService edited/deleted after the snapshot
    // was taken (section 7.5). The snapshot carries expectedVersion;
    // deploySnapshot must honour it instead of forcing current.
    @Test
    void r4DeploySnapshotHonoursSnapshotVersion() throws Exception {
        String tenant = fixture("army-r4-ds");
        String dmnXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\""
                + " id=\"defs-armyDecision\" name=\"armyDecision\""
                + " namespace=\"http://example/armyDecision\">"
                + "<decision id=\"armyDecision\" name=\"armyDecision\">"
                + "<decisionTable id=\"t\" hitPolicy=\"FIRST\">"
                + "<input id=\"in\" label=\"Salary\"><inputExpression"
                + " id=\"ie\" typeRef=\"number\"><text>salary</text>"
                + "</inputExpression></input>"
                + "<output id=\"out\" label=\"Score\" name=\"score\""
                + " typeRef=\"number\"/>"
                + "<rule id=\"r1\"><inputEntry id=\"e1\"><text>-</text>"
                + "</inputEntry><outputEntry id=\"o1\"><text>10</text>"
                + "</outputEntry></rule></decisionTable></decision>"
                + "</definitions>";
        ok(post("/api/modeling/definitions"), tenant,
                "{\"type\":\"dmn\",\"key\":\"armyDecision\","
                        + "\"name\":\"armyDecision\",\"content\":{},"
                        + "\"xml\":" + mapper.writeValueAsString(dmnXml)
                        + "}");
        ok(put("/api/platform-api/decision-service-models/armySvc"), tenant,
                "{\"name\":\"Original\",\"outputDecisions\":[{"
                        + "\"decisionKey\":\"armyDecision\","
                        + "\"inputMappings\":[],\"outputMappings\":[]}],"
                        + "\"encapsulatedDecisions\":[]}");
        // Phase 1 snapshot (with its version token), then editor edit.
        ObjectNode snapshot = decisionServices.modelSnapshot(tenant,
                "armySvc");
        int snapshotVersion = decisionServices.modelVersion(tenant,
                "armySvc");
        snapshot.put("expectedVersion", snapshotVersion);
        ok(put("/api/platform-api/decision-service-models/armySvc"), tenant,
                "{\"name\":\"Edited\",\"expectedVersion\":"
                        + snapshotVersion + ",\"outputDecisions\":[{"
                        + "\"decisionKey\":\"armyDecision\","
                        + "\"inputMappings\":[],\"outputMappings\":[]}],"
                        + "\"encapsulatedDecisions\":[]}");
        // Phase 2 redeploy of the stale snapshot: conflict, edit intact.
        assertThatThrownBy(() -> decisionServices.deploySnapshot(tenant,
                "armySvc", snapshot.deepCopy()))
                .as("stale snapshot must not overwrite the editor edit")
                .isInstanceOf(RuntimeException.class);
        assertThat(decisionServices.getModel(tenant, "armySvc").name())
                .isEqualTo("Edited");
        // Delete after snapshot: stale snapshot must not resurrect it.
        int editedVersion = decisionServices.modelVersion(tenant, "armySvc");
        ObjectNode snapshot2 = decisionServices.modelSnapshot(tenant,
                "armySvc");
        snapshot2.put("expectedVersion", editedVersion);
        decisionServices.deleteModel(tenant, "armySvc");
        assertThatThrownBy(() -> decisionServices.deploySnapshot(tenant,
                "armySvc", snapshot2.deepCopy()))
                .as("stale snapshot must not resurrect a deleted service")
                .isInstanceOf(RuntimeException.class);
        assertThat(statusOf(
                get("/api/platform-api/decision-service-models/armySvc"),
                "admin", tenant, ADMIN, null)).isEqualTo(404);
    }

    // R5: audit dependency is constructor-required, never optional
    // fail-open setter injection. Since the audit port extraction
    // the required type is the audit.api.AuditTrail port, not the
    // concrete UnifiedAuditService.
    @Test
    void r5AuditDependencyIsRequired() throws Exception {
        Class<?> service = Class.forName(
                "com.example.spike.design.application.AppPackageService");
        assertThat(java.util.Arrays.stream(service.getDeclaredMethods())
                .anyMatch(m -> m.getName().equals("setAudit")))
                .as("no optional setAudit setter").isFalse();
        assertThat(java.util.Arrays.stream(service.getDeclaredConstructors())
                .flatMap(c -> java.util.Arrays.stream(
                        c.getParameterTypes()))
                .anyMatch(t -> t.getName().equals(
                        "com.example.spike.audit.api.AuditTrail")))
                .as("constructor requires AuditTrail port").isTrue();
        assertThat(java.util.Arrays.stream(service.getDeclaredConstructors())
                .flatMap(c -> java.util.Arrays.stream(
                        c.getParameterTypes()))
                .anyMatch(t -> t.getSimpleName()
                        .equals("UnifiedAuditService")))
                .as("constructor does not require the concrete"
                        + " UnifiedAuditService").isFalse();
    }

    // R2B: multi DEPLOYED + FAILED on top: default rollback restores
    // the newest DEPLOYED truth, not the previous one.
    @Test
    void r2bDefaultRollbackAfterFailedRestoresLatestDeployed()
            throws Exception {
        String tenant = fixture("army-r2b");
        deploy(tenant);
        ok(post("/api/pages"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"pageOneV2\",\"expectedVersion\":2,\"components\":"
                        + "[{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\",\"datasource\":{\"type\":\"static\",\"options\":[{\"name\":\"row-a\"}]},\"columns\":[{\"field\":\"name\",\"label\":\"Name\"}]}]}");
        deploy(tenant);
        ok(post("/api/pages"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"pageOneV3\",\"expectedVersion\":4,\"components\":"
                        + "[{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\",\"datasource\":{\"type\":\"static\",\"options\":[{\"name\":\"row-a\"}]},\"columns\":[{\"field\":\"name\",\"label\":\"Name\"}]}]}");
        JsonNode v3 = deploy(tenant);
        assertThat(v3.path("version").asInt()).isEqualTo(3);
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"ghostPage\",\"name\":\"Ghost\",\"type\":\"page\","
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"ghostPage\"}");
        JsonNode failed = deploy(tenant);
        assertThat(failed.path("status").asText()).isNotEqualTo("DEPLOYED");
        JsonNode restored = ok(
                post("/api/design/apps/appOne/package/rollback"), tenant,
                "{\"workspaceKey\":\"ws\"}");
        assertThat(restored.path("sourceVersion").asInt())
                .as("default after FAILED restores latest DEPLOYED v3")
                .isEqualTo(3);
        assertThat(restored.path("status").asText()).isEqualTo("DEPLOYED");
    }

    // R3 controller gates: reader 403, approval 409, unknown-app 404
    // and cross-tenant 404 each audit exactly one FAILURE; a service
    // rejection (empty deploy 422) still audits exactly once total.
    @Test
    void r3ControllerGateRejectionsAuditedOnce() throws Exception {
        String tenant = fixture("army-r3");
        deploy(tenant);
        int base = packageAudit(tenant).size();
        assertThat(statusOf(post("/api/design/apps/appOne/package/deploy"),
                "reader1", tenant, READER, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(403);
        assertThat(packageAudit(tenant).size()).isEqualTo(base + 1);
        assertThat(statusOf(
                post("/api/design/apps/appOne/package/rollback"),
                "reader1", tenant, READER, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(403);
        assertThat(packageAudit(tenant).size()).isEqualTo(base + 2);
        // Approval gate.
        ok(put("/api/design/governance/apps/appOne/policy"), tenant,
                "{\"approvalRequired\":true}");
        assertThat(statusOf(post("/api/design/apps/appOne/package/deploy"),
                "admin", tenant, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(409);
        assertThat(packageAudit(tenant).size()).isEqualTo(base + 3);
        ok(put("/api/design/governance/apps/appOne/policy"), tenant,
                "{\"approvalRequired\":false}");
        // Unknown app 404 (gate or service path: exactly one FAILURE).
        assertThat(statusOf(post("/api/design/apps/nope/package/deploy"),
                "admin", tenant, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(404);
        assertThat(packageAudit(tenant).size()).isEqualTo(base + 4);
        // Cross-tenant: audit lands in caller tenant, once.
        String other = tenant("army-r3-other");
        assertThat(statusOf(post("/api/design/apps/appOne/package/deploy"),
                "admin", other, ADMIN, "{\"workspaceKey\":\"ws\"}"))
                .isEqualTo(404);
        assertThat(packageAudit(other).size()).isEqualTo(1);
        assertThat(packageAudit(tenant).size()).isEqualTo(base + 4);
        var failures = packageAudit(tenant).stream()
                .filter(i -> "FAILURE".equals(
                        i.path("outcome").asText(
                                i.path("status").asText())))
                .count();
        assertThat(failures).isGreaterThanOrEqualTo(4);
    }
}
