package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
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

import com.example.spike.identity.access.AppAccessService;
import com.example.spike.identity.application.IdentityClaimMapper;

/**
 * STEPUP R1 regression (major, assurance lane, vote 10/12): package
 * rollback and identity-config rollback are the same consequence
 * class as deploy / identity-config, so a pwd-only caller must not
 * bypass the MFA step-up gate through them. Pins:
 * <ul>
 *   <li>action {@code rollback} on package rollback and
 *       {@code identity-rollback} on identity rollback: 403
 *       IDENTITY_STEP_UP_REQUIRED + stepUpUrl for the action,
 *       exactly one FAILURE audit, fail-closed (no new package
 *       version / identity source unchanged); MFA-satisfied passes;</li>
 *   <li>alias for already-configured policies: actions=[deploy]
 *       still gates rollback, actions=[identity-config] still gates
 *       identity-rollback (no silent hole on old tenants), while an
 *       unrelated action list does not gate;</li>
 *   <li>PUT step-up-policy with an unknown action is 400 and leaves
 *       the stored policy unchanged (reported == real);</li>
 *   <li>same-class call-site in identity scope:
 *       {@code deprovision-policy} PUT is gated the same way.</li>
 * </ul>
 * Dev-header callers bypass step-up by design, so the authenticated
 * path uses a mapped-identity request attribute, exactly what
 * JwtIdentityBridgeFilter sets for a Bearer token.
 */
@SpringBootTest
class StepUpRollbackGateTest {

    private static final String DESIGN_GROUPS =
            "access-modeling-write,access-forms,access-design";
    private static final String MAPPED_ATTRIBUTE =
            "spike.identity.mappedIdentity";
    private static final String IDENTITY_BODY =
            "{\"mode\":\"dev-header\",\"preset\":\"cognito\","
            + "\"issuerUri\":\"https://cognito-idp.example.com/pool\","
            + "\"clientId\":\"client-1\","
            + "\"clientSecretRef\":\"secret://idp-client-secret\","
            + "\"redirectUri\":\"http://localhost:8080"
            + "/api/identity/callback\","
            + "\"postLogoutRedirectUri\":\"http://localhost:5173/\","
            + "\"scopes\":\"openid profile email\","
            + "\"defaultTenant\":\"default\","
            + "\"opaqueTokenIntrospection\":false}";

    @Autowired private WebApplicationContext context;
    @Autowired private AppAccessService access;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private IdentityClaimMapper.MappedIdentity mapped(String tenant,
            String acr, List<String> amr) {
        return new IdentityClaimMapper.MappedIdentity("stepup-admin",
                "sub-stepup", tenant, List.of(), List.of(), "StepUp",
                "stepup@example.com", null, List.of(), null, false, null,
                acr, amr, Instant.now(), null);
    }

    private MvcResult call(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String groups, String body,
            IdentityClaimMapper.MappedIdentity mapped) throws Exception {
        var request = builder.header("X-User", "stepup-admin")
                .header("X-Tenant", tenant).header("X-Groups", groups);
        if (mapped != null) {
            request = request.requestAttr(MAPPED_ATTRIBUTE, mapped);
        }
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return mvc.perform(request).andReturn();
    }

    private void ok(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String groups, String body) throws Exception {
        MvcResult r = call(builder, tenant, groups, body, null);
        assertThat(r.getResponse().getStatus())
                .as("body=%s", r.getResponse().getContentAsString())
                .isEqualTo(200);
    }

    private void assertStepUpBody(MvcResult result, String action)
            throws Exception {
        String body = result.getResponse().getContentAsString();
        assertThat(result.getResponse().getStatus())
                .as("body=%s", body).isEqualTo(403);
        JsonNode json = mapper.readTree(body);
        assertThat(json.path("errorCode").asText())
                .isEqualTo("IDENTITY_STEP_UP_REQUIRED");
        assertThat(json.path("stepUpUrl").asText())
                .isEqualTo("/api/identity/step-up?action=" + action);
        assertThat(body).doesNotContain("stackTrace")
                .doesNotContain("INTERNAL_ERROR");
    }

    /** Unified CONFIG audit count by action prefix + outcome. */
    private int auditCount(String tenant, String prefix, String outcome)
            throws Exception {
        MvcResult r = call(get("/api/audit/search?x=1"
                + "&limit=100"), tenant, DESIGN_GROUPS + ",access-hub",
                null, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode items = mapper.readTree(
                r.getResponse().getContentAsString()).path("items");
        int n = 0;
        for (JsonNode item : items) {
            if (item.path("action").asText().startsWith(prefix)
                    && (outcome == null || outcome.equals(
                            item.path("outcome").asText()))) {
                n++;
            }
        }
        return n;
    }

    private int packageVersionCount(String tenant) throws Exception {
        MvcResult r = call(get("/api/design/apps/appOne/package"
                + "/versions?workspaceKey=ws"), tenant, DESIGN_GROUPS,
                null, null);
        assertThat(r.getResponse().getStatus())
                .as("body=%s", r.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString())
                .size();
    }

    private JsonNode identityTrail(String tenant) throws Exception {
        MvcResult r = call(get("/api/identity/admin/provider/audit"),
                tenant, "admin", null, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    private String identitySource(String tenant) throws Exception {
        MvcResult r = call(get("/api/identity/admin/provider"), tenant,
                "admin", null, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString())
                .path("source").asText();
    }

    private void policy(String tenant, boolean enabled,
            List<String> actions) {
        access.upsertStepUpPolicy(tenant, enabled, List.of("urn:mfa"),
                List.of("mfa"), 900L, actions, null);
    }

    @Test
    void packageRollbackGatedWithDeployAliasAndAuditsOnce()
            throws Exception {
        String tenant = "stepupr1-pkg-"
                + UUID.randomUUID().toString().substring(0, 8);
        ok(post("/api/design/workspaces"), tenant, DESIGN_GROUPS,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), tenant, DESIGN_GROUPS,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        ok(post("/api/pages"), tenant, DESIGN_GROUPS,
                "{\"key\":\"pageOne\",\"name\":\"pageOne\",\"components\":"
                        + "[{\"id\":\"t\",\"type\":\"datatable\","
                        + "\"label\":\"T\",\"datasource\":{\"type\":"
                        + "\"static\",\"options\":[{\"name\":\"row-a\"}]},"
                        + "\"columns\":[{\"field\":\"name\","
                        + "\"label\":\"Name\"}]}]}");
        ok(post("/api/design/models"), tenant, DESIGN_GROUPS,
                "{\"key\":\"pageOne\",\"name\":\"Page One\",\"type\":"
                        + "\"page\",\"expectedVersion\":1,"
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"pageOne\"}");
        ok(post("/api/design/apps/appOne/package/deploy"), tenant,
                DESIGN_GROUPS, "{\"workspaceKey\":\"ws\"}");
        ok(post("/api/pages"), tenant, DESIGN_GROUPS,
                "{\"key\":\"pageOne\",\"name\":\"pageOneV2\",\"expectedVersion\":2,\"components\":[{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\",\"datasource\":{\"type\":\"static\",\"options\":[{\"name\":\"row-a\"}]},\"columns\":[{\"field\":\"name\",\"label\":\"Name\"}]}]}");
        ok(post("/api/design/apps/appOne/package/deploy"), tenant,
                DESIGN_GROUPS, "{\"workspaceKey\":\"ws\"}");
        assertThat(packageVersionCount(tenant)).isEqualTo(2);
        int failureBase = auditCount(tenant, "app-package.", "FAILURE");
        try {
            // Old policy actions=[deploy] must still gate rollback.
            policy(tenant, true, List.of("deploy"));
            MvcResult denied = call(
                    post("/api/design/apps/appOne/package/rollback"),
                    tenant, DESIGN_GROUPS,
                    "{\"workspaceKey\":\"ws\",\"version\":1}",
                    mapped(tenant, "pwd", List.of("pwd")));
            assertStepUpBody(denied, "rollback");
            assertThat(auditCount(tenant, "app-package.", "FAILURE"))
                    .isEqualTo(failureBase + 1);
            assertThat(packageVersionCount(tenant)).isEqualTo(2);

            // MFA satisfied: rollback runs, one SUCCESS, new version.
            int successBase = auditCount(tenant, "app-package.",
                    "SUCCESS");
            MvcResult allowed = call(
                    post("/api/design/apps/appOne/package/rollback"),
                    tenant, DESIGN_GROUPS,
                    "{\"workspaceKey\":\"ws\",\"version\":1}",
                    mapped(tenant, "urn:mfa", List.of("mfa")));
            assertThat(allowed.getResponse().getStatus())
                    .as("body=%s",
                            allowed.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(packageVersionCount(tenant)).isEqualTo(3);
            assertThat(auditCount(tenant, "app-package.", "SUCCESS"))
                    .isEqualTo(successBase + 1);
            assertThat(auditCount(tenant, "app-package.", "FAILURE"))
                    .isEqualTo(failureBase + 1);

            // Explicit new action gates too.
            policy(tenant, true, List.of("rollback"));
            MvcResult denied2 = call(
                    post("/api/design/apps/appOne/package/rollback"),
                    tenant, DESIGN_GROUPS,
                    "{\"workspaceKey\":\"ws\",\"version\":2}",
                    mapped(tenant, "pwd", List.of("pwd")));
            assertStepUpBody(denied2, "rollback");
            assertThat(auditCount(tenant, "app-package.", "FAILURE"))
                    .isEqualTo(failureBase + 2);
            assertThat(packageVersionCount(tenant)).isEqualTo(3);

            // Unrelated action list does not gate rollback.
            policy(tenant, true, List.of("identity-config"));
            MvcResult unrelated = call(
                    post("/api/design/apps/appOne/package/rollback"),
                    tenant, DESIGN_GROUPS,
                    "{\"workspaceKey\":\"ws\",\"version\":2}",
                    mapped(tenant, "pwd", List.of("pwd")));
            assertThat(unrelated.getResponse().getStatus())
                    .as("body=%s", unrelated.getResponse()
                            .getContentAsString())
                    .isEqualTo(200);
            assertThat(packageVersionCount(tenant)).isEqualTo(4);

            // Policy disabled: pwd rollback passes.
            policy(tenant, false, List.of("rollback"));
            MvcResult disabled = call(
                    post("/api/design/apps/appOne/package/rollback"),
                    tenant, DESIGN_GROUPS,
                    "{\"workspaceKey\":\"ws\",\"version\":1}",
                    mapped(tenant, "pwd", List.of("pwd")));
            assertThat(disabled.getResponse().getStatus())
                    .as("body=%s", disabled.getResponse()
                            .getContentAsString())
                    .isEqualTo(200);
            assertThat(packageVersionCount(tenant)).isEqualTo(5);
        } finally {
            policy(tenant, false, List.of());
        }
    }

    @Test
    void identityRollbackGatedWithIdentityConfigAliasAndAuditsOnce()
            throws Exception {
        String tenant = "stepupr1-id-"
                + UUID.randomUUID().toString().substring(0, 8);
        ok(post("/api/identity/admin/provider/activate"), tenant,
                "admin", IDENTITY_BODY);
        assertThat(identitySource(tenant)).isEqualTo("db");
        int trailBase = identityTrail(tenant).size();
        int failureBase = auditCount(tenant, "identity.", "FAILURE");
        try {
            // Old policy actions=[identity-config] gates rollback;
            // admin gate first: non-admin gets no stepUpUrl, no audit.
            policy(tenant, true, List.of("identity-config"));
            MvcResult nonAdmin = call(
                    post("/api/identity/admin/provider/rollback"),
                    tenant, "approvers", null,
                    mapped(tenant, "pwd", List.of("pwd")));
            assertThat(nonAdmin.getResponse().getStatus()).isEqualTo(403);
            assertThat(nonAdmin.getResponse().getContentAsString())
                    .contains("IDENTITY_FORBIDDEN")
                    .doesNotContain("stepUpUrl");
            assertThat(identityTrail(tenant).size())
                    .isEqualTo(trailBase);

            MvcResult denied = call(
                    post("/api/identity/admin/provider/rollback"),
                    tenant, "admin", null,
                    mapped(tenant, "pwd", List.of("pwd")));
            assertStepUpBody(denied, "identity-rollback");
            JsonNode trail = identityTrail(tenant);
            assertThat(trail.size()).isEqualTo(trailBase + 1);
            assertThat(trail.get(0).path("action").asText())
                    .isEqualTo("ROLLBACK_REJECTED");
            assertThat(trail.get(0).path("detail").asText())
                    .contains("rejected:")
                    .contains("MFA step-up required");
            assertThat(auditCount(tenant, "identity.", "FAILURE"))
                    .isEqualTo(failureBase + 1);
            assertThat(identitySource(tenant)).isEqualTo("db");

            // MFA satisfied: rollback to env runs exactly once.
            MvcResult allowed = call(
                    post("/api/identity/admin/provider/rollback"),
                    tenant, "admin", null,
                    mapped(tenant, "urn:mfa", List.of("mfa")));
            assertThat(allowed.getResponse().getStatus())
                    .as("body=%s",
                            allowed.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(identitySource(tenant)).isEqualTo("env");
            assertThat(identityTrail(tenant).size())
                    .isEqualTo(trailBase + 2);
            assertThat(auditCount(tenant, "identity.", "FAILURE"))
                    .isEqualTo(failureBase + 1);

            // Explicit new action gates; unrelated list does not.
            ok(post("/api/identity/admin/provider/activate"), tenant,
                    "admin", IDENTITY_BODY);
            assertThat(identitySource(tenant)).isEqualTo("db");
            int trail2 = identityTrail(tenant).size();
            policy(tenant, true, List.of("identity-rollback"));
            MvcResult denied2 = call(
                    post("/api/identity/admin/provider/rollback"),
                    tenant, "admin", null,
                    mapped(tenant, "pwd", List.of("pwd")));
            assertStepUpBody(denied2, "identity-rollback");
            assertThat(identityTrail(tenant).size())
                    .isEqualTo(trail2 + 1);
            assertThat(identitySource(tenant)).isEqualTo("db");

            policy(tenant, true, List.of("deploy"));
            MvcResult unrelated = call(
                    post("/api/identity/admin/provider/rollback"),
                    tenant, "admin", null,
                    mapped(tenant, "pwd", List.of("pwd")));
            assertThat(unrelated.getResponse().getStatus())
                    .as("body=%s", unrelated.getResponse()
                            .getContentAsString())
                    .isEqualTo(200);
            assertThat(identitySource(tenant)).isEqualTo("env");
        } finally {
            policy(tenant, false, List.of());
        }
    }

    @Test
    void putPolicyUnknownAction400AndDeprovisionPolicyGated()
            throws Exception {
        String tenant = "stepupr1-put-"
                + UUID.randomUUID().toString().substring(0, 8);
        try {
            MvcResult saved = call(put("/api/identity/access"
                    + "/step-up-policy"), tenant, "admin",
                    "{\"enabled\":true,\"requiredAcr\":[\"urn:mfa\"],"
                            + "\"requiredAmr\":[\"mfa\"],"
                            + "\"maxAuthAgeSeconds\":900,\"actions\":"
                            + "[\"deploy\",\"rollback\","
                            + "\"identity-rollback\"]}",
                    null);
            assertThat(saved.getResponse().getStatus())
                    .as("body=%s",
                            saved.getResponse().getContentAsString())
                    .isEqualTo(200);
            JsonNode savedJson = mapper.readTree(
                    saved.getResponse().getContentAsString());
            assertThat(savedJson.path("actions").toString())
                    .contains("rollback").contains("identity-rollback");
            assertThat(savedJson.path("sensitiveActions").toString())
                    .contains("rollback").contains("identity-rollback");

            MvcResult bogus = call(put("/api/identity/access"
                    + "/step-up-policy"), tenant, "admin",
                    "{\"enabled\":false,\"requiredAcr\":[],"
                            + "\"requiredAmr\":[\"mfa\"],"
                            + "\"maxAuthAgeSeconds\":900,\"actions\":"
                            + "[\"deploy\",\"bogus-action\"]}",
                    null);
            assertThat(bogus.getResponse().getStatus())
                    .as("body=%s",
                            bogus.getResponse().getContentAsString())
                    .isEqualTo(400);
            JsonNode bogusJson = mapper.readTree(
                    bogus.getResponse().getContentAsString());
            assertThat(bogusJson.path("errorCode").asText())
                    .isEqualTo("IDENTITY_VALIDATION");
            assertThat(bogusJson.path("message").asText())
                    .contains("bogus-action");
            // Stored policy unchanged by the rejected PUT.
            MvcResult readBack = call(get("/api/identity/access"
                    + "/step-up-policy"), tenant, "admin", null, null);
            JsonNode policyJson = mapper.readTree(
                    readBack.getResponse().getContentAsString());
            assertThat(policyJson.path("enabled").asBoolean()).isTrue();
            assertThat(policyJson.path("actions").toString())
                    .contains("rollback")
                    .doesNotContain("bogus-action");

            // Same-class call-site: deprovision-policy PUT gated.
            policy(tenant, true, List.of("deprovision-policy"));
            int trailBase = identityTrail(tenant).size();
            int failureBase = auditCount(tenant, "identity.", "FAILURE");
            String deprovisionBody = "{\"appKey\":\"loan\","
                    + "\"strategy\":\"MANAGER\","
                    + "\"fallbackType\":\"POSITION\","
                    + "\"fallbackRef\":\"manager\","
                    + "\"notifyTargets\":[\"ops@example.com\"],"
                    + "\"notifyEnabled\":true}";
            MvcResult denied = call(put("/api/identity/access"
                    + "/deprovision-policies"), tenant, "admin",
                    deprovisionBody,
                    mapped(tenant, "pwd", List.of("pwd")));
            assertStepUpBody(denied, "deprovision-policy");
            JsonNode trail = identityTrail(tenant);
            assertThat(trail.size()).isEqualTo(trailBase + 1);
            assertThat(trail.get(0).path("action").asText())
                    .isEqualTo("DEPROVISION_POLICY_REJECTED");
            assertThat(auditCount(tenant, "identity.", "FAILURE"))
                    .isEqualTo(failureBase + 1);
            MvcResult list = call(get("/api/identity/access"
                    + "/deprovision-policies"), tenant, "admin", null,
                    null);
            assertThat(mapper.readTree(
                    list.getResponse().getContentAsString())
                    .path("items").size()).isZero();

            MvcResult allowed = call(put("/api/identity/access"
                    + "/deprovision-policies"), tenant, "admin",
                    deprovisionBody,
                    mapped(tenant, "urn:mfa", List.of("mfa")));
            assertThat(allowed.getResponse().getStatus())
                    .as("body=%s",
                            allowed.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(allowed.getResponse().getContentAsString())
                    .contains("MANAGER");
        } finally {
            policy(tenant, false, List.of());
        }
    }
}
