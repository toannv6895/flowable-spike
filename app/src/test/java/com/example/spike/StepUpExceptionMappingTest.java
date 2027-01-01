package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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
 * QA1-M345-STEPUP-500 regression: a step-up rejection thrown from a
 * controller outside the identity package (DesignController deploy)
 * must map to 403 IDENTITY_STEP_UP_REQUIRED with a structured
 * stepUpUrl, not propagate unhandled (real server: Boot 500, losing
 * errorCode/stepUpUrl). The R3 audit wrap must still record exactly
 * one FAILURE and the deploy must stay fail-closed (no new package
 * version); an MFA-satisfied caller deploys normally. The second
 * StepUpGuard caller (identity-config activate) pins the same
 * contract so the advice scope cannot regress per controller;
 * residual R2 adds exactly-one ACTIVATE_REJECTED / unified FAILURE
 * audit per identity-config rejection, no duplicate SUCCESS.
 *
 * Dev-header callers bypass step-up by design (StepUpGuard), so the
 * authenticated path is driven with a mapped-identity request
 * attribute, exactly what JwtIdentityBridgeFilter sets for a Bearer
 * token.
 */
@SpringBootTest
class StepUpExceptionMappingTest {

    private static final String ADMIN =
            "access-modeling-write,access-forms,access-design";
    private static final String MAPPED_ATTRIBUTE =
            "spike.identity.mappedIdentity";

    @Autowired private WebApplicationContext context;
    @Autowired private AppAccessService access;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private MvcResult call(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String body) throws Exception {
        var request = builder.header("X-User", "stepup-admin")
                .header("X-Tenant", tenant).header("X-Groups", ADMIN);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return mvc.perform(request).andReturn();
    }

    private void ok(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String body) throws Exception {
        MvcResult r = call(builder, tenant, body);
        assertThat(r.getResponse().getStatus())
                .as("body=%s", r.getResponse().getContentAsString())
                .isEqualTo(200);
    }

    private int packageAuditCount(String tenant) throws Exception {
        MvcResult r = mvc.perform(
                get("/api/audit/search?category=CONFIG&size=100")
                        .header("X-User", "stepup-admin")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", ADMIN + ",access-hub"))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode items = mapper.readTree(
                r.getResponse().getContentAsString()).path("items");
        int n = 0;
        for (JsonNode item : items) {
            if (item.path("action").asText().startsWith("app-package.")) {
                n++;
            }
        }
        return n;
    }

    /** Identity-admin trail rows for the tenant (newest first). */
    private JsonNode identityAuditTrail(String tenant)
            throws Exception {
        MvcResult r = mvc.perform(
                get("/api/identity/admin/provider/audit")
                        .header("X-User", "stepup-admin")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "admin"))
                .andReturn();
        assertThat(r.getResponse().getStatus())
                .as("body=%s", r.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    /** Unified CONFIG audit count for identity.* by outcome. */
    private int identityUnifiedCount(String tenant, String outcome)
            throws Exception {
        MvcResult r = mvc.perform(
                get("/api/audit/search?category=CONFIG&size=100")
                        .header("X-User", "stepup-admin")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", ADMIN + ",access-hub"))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode items = mapper.readTree(
                r.getResponse().getContentAsString()).path("items");
        int n = 0;
        for (JsonNode item : items) {
            if (item.path("action").asText().startsWith("identity.")
                    && outcome.equals(
                            item.path("outcome").asText())) {
                n++;
            }
        }
        return n;
    }

    private String identitySource(String tenant) throws Exception {
        MvcResult r = mvc.perform(
                get("/api/identity/admin/provider")
                        .header("X-User", "stepup-admin")
                        .header("X-Tenant", tenant)
                        .header("X-Groups", "admin"))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString())
                .path("source").asText();
    }

    private int packageVersionCount(String tenant) throws Exception {
        MvcResult r = call(get(
                "/api/design/apps/appOne/package/versions"
                        + "?workspaceKey=ws"), tenant, null);
        assertThat(r.getResponse().getStatus())
                .as("body=%s", r.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString())
                .size();
    }

    private IdentityClaimMapper.MappedIdentity mapped(String tenant,
            String acr, List<String> amr) {
        return new IdentityClaimMapper.MappedIdentity("stepup-admin",
                "sub-stepup", tenant, List.of(), List.of(), "StepUp",
                "stepup@example.com", null, List.of(), null, false, null,
                acr, amr, Instant.now(), null);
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
        assertThat(json.path("message").asText())
                .contains("MFA step-up required")
                .doesNotContain("stepUpUrl=");
        assertThat(body)
                .doesNotContain("IdentityException")
                .doesNotContain("stackTrace")
                .doesNotContain("INTERNAL_ERROR");
    }

    @Test
    void deployStepUpRejectionMaps403AuditsOnceAndStaysFailClosed()
            throws Exception {
        String tenant = "stepup500-deploy-"
                + UUID.randomUUID().toString().substring(0, 8);
        ok(post("/api/design/workspaces"), tenant,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        ok(post("/api/pages"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"pageOne\",\"components\":"
                        + "[{\"id\":\"t\",\"type\":\"datatable\","
                        + "\"label\":\"T\",\"datasource\":{\"type\":"
                        + "\"static\",\"options\":[{\"name\":\"row-a\"}]},"
                        + "\"columns\":[{\"field\":\"name\","
                        + "\"label\":\"Name\"}]}]}");
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"Page One\",\"type\":"
                        + "\"page\",\"expectedVersion\":1,"
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"pageOne\"}");
        ok(post("/api/design/apps/appOne/package/deploy"), tenant,
                "{\"workspaceKey\":\"ws\"}");
        int auditBase = packageAuditCount(tenant);
        assertThat(packageVersionCount(tenant)).isEqualTo(1);

        access.upsertStepUpPolicy(tenant, true, List.of("urn:mfa"),
                List.of("mfa"), 900L, List.of("deploy"), null);
        try {
            MvcResult denied = mvc.perform(
                    post("/api/design/apps/appOne/package/deploy")
                            .header("X-User", "stepup-admin")
                            .header("X-Tenant", tenant)
                            .header("X-Groups", ADMIN)
                            .requestAttr(MAPPED_ATTRIBUTE,
                                    mapped(tenant, "pwd",
                                            List.of("pwd")))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"workspaceKey\":\"ws\"}"))
                    .andReturn();
            assertStepUpBody(denied, "deploy");
            // R3: exactly one FAILURE audit, no duplicate from the
            // exception handler; fail-closed: no new version.
            assertThat(packageAuditCount(tenant))
                    .isEqualTo(auditBase + 1);
            assertThat(packageVersionCount(tenant)).isEqualTo(1);

            ok(post("/api/pages"), tenant,
                    "{\"key\":\"pageOne\",\"name\":\"pageOneV2\",\"expectedVersion\":2,\"components\":[{\"id\":\"t\",\"type\":\"datatable\",\"label\":\"T\",\"datasource\":{\"type\":\"static\",\"options\":[{\"name\":\"row-a\"}]},\"columns\":[{\"field\":\"name\",\"label\":\"Name\"}]}]}");
            MvcResult allowed = mvc.perform(
                    post("/api/design/apps/appOne/package/deploy")
                            .header("X-User", "stepup-admin")
                            .header("X-Tenant", tenant)
                            .header("X-Groups", ADMIN)
                            .requestAttr(MAPPED_ATTRIBUTE,
                                    mapped(tenant, "urn:mfa",
                                            List.of("mfa")))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"workspaceKey\":\"ws\"}"))
                    .andReturn();
            assertThat(allowed.getResponse().getStatus())
                    .as("body=%s",
                            allowed.getResponse()
                                    .getContentAsString())
                    .isEqualTo(200);
            assertThat(packageVersionCount(tenant)).isEqualTo(2);
        } finally {
            access.upsertStepUpPolicy(tenant, false, List.of(),
                    List.of("mfa"), 900L, List.of(), null);
        }
    }

    @Test
    void identityConfigStepUpRejectionMapsSameContract()
            throws Exception {
        String tenant = "stepup500-idcfg-"
                + UUID.randomUUID().toString().substring(0, 8);
        String body = "{\"mode\":\"dev-header\","
                + "\"preset\":\"cognito\","
                + "\"issuerUri\":\"https://cognito-idp"
                + ".example.com/pool\","
                + "\"clientId\":\"client-1\","
                + "\"clientSecretRef\":\"secret://"
                + "idp-client-secret\","
                + "\"redirectUri\":\"http://localhost"
                + ":8080/api/identity/callback\","
                + "\"postLogoutRedirectUri\":\"http://"
                + "localhost:5173/\","
                + "\"scopes\":\"openid profile email\","
                + "\"defaultTenant\":\"default\","
                + "\"opaqueTokenIntrospection\":false}";
        access.upsertStepUpPolicy(tenant, true, List.of("urn:mfa"),
                List.of("mfa"), 900L, List.of("identity-config"), null);
        try {
            assertThat(identityAuditTrail(tenant).size()).isZero();
            assertThat(identityUnifiedCount(tenant, "FAILURE"))
                    .isZero();
            assertThat(identityUnifiedCount(tenant, "SUCCESS"))
                    .isZero();
            // R2: each step-up rejection audits exactly one
            // ACTIVATE_REJECTED / unified FAILURE, no SUCCESS,
            // fail-closed (source stays env).
            for (int attempt = 1; attempt <= 2; attempt++) {
                MvcResult denied = mvc.perform(
                        post("/api/identity/admin/provider/activate")
                                .header("X-User", "stepup-admin")
                                .header("X-Tenant", tenant)
                                .header("X-Groups", "admin")
                                .requestAttr(MAPPED_ATTRIBUTE,
                                        mapped(tenant, "pwd",
                                                List.of("pwd")))
                                .contentType(
                                        MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn();
                assertStepUpBody(denied, "identity-config");
                JsonNode trail = identityAuditTrail(tenant);
                assertThat(trail.size()).isEqualTo(attempt);
                assertThat(trail.get(0).path("action").asText())
                        .isEqualTo("ACTIVATE_REJECTED");
                assertThat(trail.get(0).path("detail").asText())
                        .contains("rejected:")
                        .contains("MFA step-up required");
                assertThat(identityUnifiedCount(tenant, "FAILURE"))
                        .isEqualTo(attempt);
                assertThat(identityUnifiedCount(tenant, "SUCCESS"))
                        .isZero();
                assertThat(identitySource(tenant)).isEqualTo("env");
            }
            // MFA satisfied: activate succeeds once (TEST + ACTIVATE
            // SUCCESS), rejection count unchanged, no duplicates.
            MvcResult allowed = mvc.perform(
                    post("/api/identity/admin/provider/activate")
                            .header("X-User", "stepup-admin")
                            .header("X-Tenant", tenant)
                            .header("X-Groups", "admin")
                            .requestAttr(MAPPED_ATTRIBUTE,
                                    mapped(tenant, "urn:mfa",
                                            List.of("mfa")))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andReturn();
            assertThat(allowed.getResponse().getStatus())
                    .as("body=%s",
                            allowed.getResponse()
                                    .getContentAsString())
                    .isEqualTo(200);
            assertThat(identitySource(tenant)).isEqualTo("db");
            assertThat(identityAuditTrail(tenant).size())
                    .isEqualTo(4);
            assertThat(identityUnifiedCount(tenant, "FAILURE"))
                    .isEqualTo(2);
            assertThat(identityUnifiedCount(tenant, "SUCCESS"))
                    .isEqualTo(2);
        } finally {
            access.upsertStepUpPolicy(tenant, false, List.of(),
                    List.of("mfa"), 900L, List.of(), null);
        }
    }
}
