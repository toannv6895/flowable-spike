package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.example.spike.identity.access.StepUpPolicy;
import com.example.spike.identity.access.StepUpPolicyRepository;
import com.example.spike.identity.application.IdentityClaimMapper;

/**
 * STEPUP residual (major, assurance lane): the step-up policy must
 * not be self-toggleable by the very session it gates. While a
 * tenant policy is enabled, a PUT that weakens it (disable, narrow
 * actions, loosen acr/amr, raise max auth age, raise/remove the
 * authority threshold) requires fresh MFA evaluated against the
 * CURRENT policy, regardless of which actions the policy lists;
 * rejection is 403 IDENTITY_STEP_UP_REQUIRED, fail-closed and
 * audits STEP_UP_POLICY_REJECTED / unified FAILURE exactly once.
 * Admin gate stays first (non-admin: no stepUpUrl, no audit).
 * Strengthening, no-op and enabling from disabled stay allowed for
 * a pwd admin (bootstrap); dev-header/system callers keep the
 * existing break-glass bypass (own-decision, no session to step
 * up). Also pins the minor: missing maxAuthAgeSeconds defaults to
 * 900 (never 500), non-positive is a clear 400, and a legacy row
 * with null max age reads back / evaluates as the 900 default.
 * QA2 retest residual: maxAuthAgeSeconds=Long.MAX must not store
 * (400 above the 86400 cap) and a legacy row already holding it
 * must evaluate overflow-safe — pwd PUT/evaluate is 403 + audit,
 * never a 500 ArithmeticException.
 */
@SpringBootTest
class StepUpPolicySelfToggleTest {

    private static final String MAPPED_ATTRIBUTE =
            "spike.identity.mappedIdentity";
    private static final String POLICY_URL =
            "/api/identity/access/step-up-policy";

    @Autowired private WebApplicationContext context;
    @Autowired private AppAccessService access;
    @Autowired private StepUpPolicyRepository policies;
    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private IdentityClaimMapper.MappedIdentity mapped(String tenant,
            String acr, List<String> amr, Instant authTime) {
        return new IdentityClaimMapper.MappedIdentity("stepup-admin",
                "sub-stepup", tenant, List.of(), List.of(), "StepUp",
                "stepup@example.com", null, List.of(), null, false, null,
                acr, amr, authTime, null);
    }

    private IdentityClaimMapper.MappedIdentity pwd(String tenant) {
        return mapped(tenant, "pwd", List.of("pwd"), Instant.now());
    }

    private IdentityClaimMapper.MappedIdentity mfa(String tenant) {
        return mapped(tenant, "urn:mfa", List.of("mfa"), Instant.now());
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

    private MvcResult putPolicy(String tenant, String groups, String body,
            IdentityClaimMapper.MappedIdentity mapped) throws Exception {
        return call(put(POLICY_URL), tenant, groups, body, mapped);
    }

    private JsonNode readPolicy(String tenant) throws Exception {
        MvcResult r = call(get(POLICY_URL), tenant, "admin", null, null);
        assertThat(r.getResponse().getStatus())
                .as("body=%s", r.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    private JsonNode identityTrail(String tenant) throws Exception {
        MvcResult r = call(get("/api/identity/admin/provider/audit"),
                tenant, "admin", null, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    private int auditCount(String tenant, String prefix, String outcome)
            throws Exception {
        MvcResult r = call(get("/api/audit/search?category=CONFIG"
                + "&limit=100"), tenant, "access-hub,admin", null, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode items = mapper.readTree(
                r.getResponse().getContentAsString()).path("items");
        int n = 0;
        for (JsonNode item : items) {
            if (item.path("action").asText().startsWith(prefix)
                    && outcome.equals(item.path("outcome").asText())) {
                n++;
            }
        }
        return n;
    }

    private void assertStepUpDenied(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        assertThat(result.getResponse().getStatus())
                .as("body=%s", body).isEqualTo(403);
        JsonNode json = mapper.readTree(body);
        assertThat(json.path("errorCode").asText())
                .isEqualTo("IDENTITY_STEP_UP_REQUIRED");
        assertThat(json.path("stepUpUrl").asText())
                .isEqualTo("/api/identity/step-up?action=step-up-policy");
        assertThat(body).doesNotContain("stackTrace")
                .doesNotContain("INTERNAL_ERROR");
    }

    private static String body(boolean enabled, String acr, String amr,
            String maxAge, String actions, String threshold) {
        return "{\"enabled\":" + enabled
                + ",\"requiredAcr\":" + acr
                + ",\"requiredAmr\":" + amr
                + (maxAge == null ? "" : ",\"maxAuthAgeSeconds\":" + maxAge)
                + ",\"actions\":" + actions
                + ",\"authorityThreshold\":" + threshold + "}";
    }

    private static String strong(boolean enabled) {
        return body(enabled, "[\"urn:mfa\"]", "[\"mfa\"]", "900",
                "[\"deploy\",\"identity-config\"]", "null");
    }

    private void seed(String tenant, boolean enabled,
            List<String> actions, Double threshold) {
        access.upsertStepUpPolicy(tenant, enabled, List.of("urn:mfa"),
                List.of("mfa"), 900L, actions, threshold);
    }

    @Test
    void pwdAdminCannotDisableOrNarrowEnabledPolicy() throws Exception {
        String tenant = "stepup-self-"
                + UUID.randomUUID().toString().substring(0, 8);
        try {
            seed(tenant, true, List.of("deploy", "identity-config"),
                    null);
            int trailBase = identityTrail(tenant).size();
            int failureBase = auditCount(tenant, "identity.", "FAILURE");

            // Non-admin first: no stepUpUrl leak, no audit, no change.
            MvcResult nonAdmin = putPolicy(tenant, "approvers",
                    strong(false), pwd(tenant));
            assertThat(nonAdmin.getResponse().getStatus()).isEqualTo(403);
            assertThat(nonAdmin.getResponse().getContentAsString())
                    .contains("IDENTITY_FORBIDDEN")
                    .doesNotContain("stepUpUrl");
            assertThat(identityTrail(tenant).size()).isEqualTo(trailBase);
            assertThat(readPolicy(tenant).path("enabled").asBoolean())
                    .isTrue();

            // Every weakening variant is gated for a pwd admin, each
            // rejection audits exactly once and changes nothing.
            String[] weakenings = {
                strong(false),
                body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "900",
                        "[\"deploy\"]", "null"),
                body(true, "[\"urn:mfa\"]", "[]", "900",
                        "[\"deploy\",\"identity-config\"]", "null"),
                body(true, "[]", "[\"mfa\"]", "900",
                        "[\"deploy\",\"identity-config\"]", "null"),
                body(true, "[\"urn:mfa\",\"pwd\"]", "[\"mfa\"]", "900",
                        "[\"deploy\",\"identity-config\"]", "null"),
                body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "3600",
                        "[\"deploy\",\"identity-config\"]", "null"),
            };
            for (int i = 0; i < weakenings.length; i++) {
                MvcResult denied = putPolicy(tenant, "admin",
                        weakenings[i], pwd(tenant));
                assertStepUpDenied(denied);
                JsonNode trail = identityTrail(tenant);
                assertThat(trail.size()).isEqualTo(trailBase + i + 1);
                assertThat(trail.get(0).path("action").asText())
                        .isEqualTo("STEP_UP_POLICY_REJECTED");
                assertThat(auditCount(tenant, "identity.", "FAILURE"))
                        .isEqualTo(failureBase + i + 1);
                JsonNode policy = readPolicy(tenant);
                assertThat(policy.path("enabled").asBoolean()).isTrue();
                assertThat(policy.path("actions").toString())
                        .contains("deploy").contains("identity-config");
                assertThat(policy.path("maxAuthAgeSeconds").asLong())
                        .isEqualTo(900L);
                assertThat(policy.path("requiredAmr").toString())
                        .contains("mfa");
            }

            // Stale MFA does not satisfy the weakening gate either.
            MvcResult stale = putPolicy(tenant, "admin", strong(false),
                    mapped(tenant, "urn:mfa", List.of("mfa"),
                            Instant.now().minusSeconds(3600)));
            assertStepUpDenied(stale);
            assertThat(identityTrail(tenant).size())
                    .isEqualTo(trailBase + weakenings.length + 1);
            assertThat(readPolicy(tenant).path("enabled").asBoolean())
                    .isTrue();

            // Unknown action stays a 400 validation error (admin
            // only), no step-up audit, policy unchanged.
            int trailBefore400 = identityTrail(tenant).size();
            MvcResult bogus = putPolicy(tenant, "admin",
                    body(false, "[\"urn:mfa\"]", "[\"mfa\"]", "900",
                            "[\"bogus-x\"]", "null"), pwd(tenant));
            assertThat(bogus.getResponse().getStatus())
                    .as("body=%s",
                            bogus.getResponse().getContentAsString())
                    .isEqualTo(400);
            assertThat(identityTrail(tenant).size())
                    .isEqualTo(trailBefore400);
            assertThat(readPolicy(tenant).path("enabled").asBoolean())
                    .isTrue();

            // No-op and strengthening PUTs stay allowed for pwd.
            MvcResult noop = putPolicy(tenant, "admin", strong(true),
                    pwd(tenant));
            assertThat(noop.getResponse().getStatus())
                    .as("body=%s", noop.getResponse().getContentAsString())
                    .isEqualTo(200);
            MvcResult strengthen = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "600",
                            "[\"deploy\",\"identity-config\",\"rollback\"]",
                            "null"), pwd(tenant));
            assertThat(strengthen.getResponse().getStatus())
                    .as("body=%s",
                            strengthen.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(readPolicy(tenant).path("maxAuthAgeSeconds")
                    .asLong()).isEqualTo(600L);
            // Restore the seeded shape as MFA for the disable below.
            seed(tenant, true, List.of("deploy", "identity-config"),
                    null);

            // Fresh MFA may disable; then a pwd admin may re-enable
            // (bootstrap) and a dev-header caller keeps break-glass.
            MvcResult disabled = putPolicy(tenant, "admin", strong(false),
                    mfa(tenant));
            assertThat(disabled.getResponse().getStatus())
                    .as("body=%s",
                            disabled.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(readPolicy(tenant).path("enabled").asBoolean())
                    .isFalse();
            MvcResult reenabled = putPolicy(tenant, "admin", strong(true),
                    pwd(tenant));
            assertThat(reenabled.getResponse().getStatus())
                    .as("body=%s",
                            reenabled.getResponse().getContentAsString())
                    .isEqualTo(200);
            MvcResult breakGlass = putPolicy(tenant, "admin",
                    strong(false), null);
            assertThat(breakGlass.getResponse().getStatus())
                    .as("body=%s",
                            breakGlass.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(readPolicy(tenant).path("enabled").asBoolean())
                    .isFalse();
        } finally {
            seed(tenant, false, List.of(), null);
        }
    }

    @Test
    void narrowingFromAllActionsAndThresholdRaiseAreGated()
            throws Exception {
        String tenant = "stepup-self2-"
                + UUID.randomUUID().toString().substring(0, 8);
        try {
            // actions=[] means every sensitive action; listing a
            // subset narrows even though the list grows.
            seed(tenant, true, List.of(), 1000.0);
            MvcResult narrow = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "900",
                            "[\"deploy\"]", "1000"), pwd(tenant));
            assertStepUpDenied(narrow);
            // Raising or removing the authority threshold weakens.
            MvcResult raise = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "900", "[]",
                            "2000"), pwd(tenant));
            assertStepUpDenied(raise);
            MvcResult remove = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "900", "[]",
                            "null"), pwd(tenant));
            assertStepUpDenied(remove);
            JsonNode policy = readPolicy(tenant);
            assertThat(policy.path("enabled").asBoolean()).isTrue();
            assertThat(policy.path("actions").size()).isZero();
            assertThat(policy.path("authorityThreshold").asDouble())
                    .isEqualTo(1000.0);
            // Lowering the threshold strengthens: pwd allowed.
            MvcResult lower = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "900", "[]",
                            "500"), pwd(tenant));
            assertThat(lower.getResponse().getStatus())
                    .as("body=%s", lower.getResponse().getContentAsString())
                    .isEqualTo(200);

            // Alias-aware: [deploy] already gates rollback, so
            // spelling both out is not a weakening; dropping deploy
            // for rollback alone is.
            seed(tenant, true, List.of("deploy"), null);
            MvcResult spelled = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "900",
                            "[\"deploy\",\"rollback\"]", "null"),
                    pwd(tenant));
            assertThat(spelled.getResponse().getStatus())
                    .as("body=%s",
                            spelled.getResponse().getContentAsString())
                    .isEqualTo(200);
            seed(tenant, true, List.of("deploy"), null);
            MvcResult dropDeploy = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "900",
                            "[\"rollback\"]", "null"), pwd(tenant));
            assertStepUpDenied(dropDeploy);
        } finally {
            seed(tenant, false, List.of(), null);
        }
    }

    @Test
    void missingMaxAuthAgeDefaultsAndInvalidValuesAre400()
            throws Exception {
        String tenant = "stepup-self3-"
                + UUID.randomUUID().toString().substring(0, 8);
        try {
            MvcResult saved = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", null,
                            "[\"deploy\"]", "null"), null);
            assertThat(saved.getResponse().getStatus())
                    .as("body=%s", saved.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(mapper.readTree(
                    saved.getResponse().getContentAsString())
                    .path("maxAuthAgeSeconds").asLong()).isEqualTo(900L);
            assertThat(readPolicy(tenant).path("maxAuthAgeSeconds")
                    .asLong()).isEqualTo(900L);

            for (String bad : new String[] {"0", "-5"}) {
                MvcResult rejected = putPolicy(tenant, "admin",
                        body(true, "[\"urn:mfa\"]", "[\"mfa\"]", bad,
                                "[\"deploy\"]", "null"), null);
                assertThat(rejected.getResponse().getStatus())
                        .as("body=%s", rejected.getResponse()
                                .getContentAsString())
                        .isEqualTo(400);
                assertThat(rejected.getResponse().getContentAsString())
                        .contains("maxAuthAgeSeconds");
                assertThat(readPolicy(tenant).path("maxAuthAgeSeconds")
                        .asLong()).isEqualTo(900L);
            }
            MvcResult badThreshold = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "900",
                            "[\"deploy\"]", "-1"), null);
            assertThat(badThreshold.getResponse().getStatus())
                    .isEqualTo(400);
            MvcResult nullAmr = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[null]", "900",
                            "[\"deploy\"]", "null"), null);
            assertThat(nullAmr.getResponse().getStatus())
                    .as("body=%s",
                            nullAmr.getResponse().getContentAsString())
                    .isEqualTo(400);

            // Legacy row with null max age: read-back and evaluation
            // use the 900 default instead of 500 / unbounded.
            StepUpPolicy legacy = policies.findByTenantId(tenant)
                    .orElseThrow();
            legacy.setMaxAuthAgeSeconds(null);
            policies.save(legacy);
            assertThat(readPolicy(tenant).path("maxAuthAgeSeconds")
                    .asLong()).isEqualTo(900L);
            var stale = access.evaluateStepUp(tenant, "deploy",
                    "urn:mfa", List.of("mfa"),
                    Instant.now().minusSeconds(1000), null);
            assertThat(stale.required()).isTrue();
            assertThat(stale.satisfied()).isFalse();
            var fresh = access.evaluateStepUp(tenant, "deploy",
                    "urn:mfa", List.of("mfa"), Instant.now(), null);
            assertThat(fresh.satisfied()).isTrue();
        } finally {
            seed(tenant, false, List.of(), null);
        }
    }

    @Test
    void maxAuthAgeLongMaxIsCappedAndLegacyRowDoesNot500()
            throws Exception {
        String tenant = "stepup-maxage-"
                + UUID.randomUUID().toString().substring(0, 8);
        String longMax = String.valueOf(Long.MAX_VALUE);
        try {
            seed(tenant, true, List.of("deploy", "identity-config"),
                    null);
            int trailBase = identityTrail(tenant).size();
            int failureBase = auditCount(tenant, "identity.", "FAILURE");

            // Above the cap is a validation 400 for every caller
            // class (fresh MFA weakening, pwd, break-glass): the
            // value is never stored, policy/audit unchanged.
            for (var caller : new IdentityClaimMapper.MappedIdentity[] {
                    mfa(tenant), pwd(tenant), null}) {
                MvcResult rejected = putPolicy(tenant, "admin",
                        body(true, "[\"urn:mfa\"]", "[\"mfa\"]", longMax,
                                "[\"deploy\",\"identity-config\"]",
                                "null"), caller);
                assertThat(rejected.getResponse().getStatus())
                        .as("body=%s", rejected.getResponse()
                                .getContentAsString())
                        .isEqualTo(400);
                assertThat(rejected.getResponse().getContentAsString())
                        .contains("maxAuthAgeSeconds").contains("86400");
            }
            MvcResult capPlusOne = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "86401",
                            "[\"deploy\",\"identity-config\"]", "null"),
                    mfa(tenant));
            assertThat(capPlusOne.getResponse().getStatus())
                    .isEqualTo(400);
            assertThat(readPolicy(tenant).path("maxAuthAgeSeconds")
                    .asLong()).isEqualTo(900L);
            assertThat(identityTrail(tenant).size()).isEqualTo(trailBase);
            assertThat(auditCount(tenant, "identity.", "FAILURE"))
                    .isEqualTo(failureBase);

            // Exactly at the cap is accepted (fresh MFA weakening).
            MvcResult atCap = putPolicy(tenant, "admin",
                    body(true, "[\"urn:mfa\"]", "[\"mfa\"]", "86400",
                            "[\"deploy\",\"identity-config\"]", "null"),
                    mfa(tenant));
            assertThat(atCap.getResponse().getStatus())
                    .as("body=%s",
                            atCap.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(readPolicy(tenant).path("maxAuthAgeSeconds")
                    .asLong()).isEqualTo(86400L);
            seed(tenant, true, List.of("deploy", "identity-config"),
                    null);

            // Legacy row already holding Long.MAX (written before
            // the cap / straight in the DB): evaluate must be
            // overflow-safe, with the effective age clamped to the
            // cap, instead of ArithmeticException -> 500.
            StepUpPolicy legacy = policies.findByTenantId(tenant)
                    .orElseThrow();
            legacy.setMaxAuthAgeSeconds(Long.MAX_VALUE);
            policies.save(legacy);
            assertThat(readPolicy(tenant).path("maxAuthAgeSeconds")
                    .asLong()).isEqualTo(Long.MAX_VALUE);
            var pwdDecision = access.evaluateStepUp(tenant, "deploy",
                    "pwd", List.of("pwd"), Instant.now(), null);
            assertThat(pwdDecision.required()).isTrue();
            assertThat(pwdDecision.satisfied()).isFalse();
            var freshMfa = access.evaluateStepUp(tenant, "deploy",
                    "urn:mfa", List.of("mfa"), Instant.now(), null);
            assertThat(freshMfa.satisfied()).isTrue();
            var staleMfa = access.evaluateStepUp(tenant, "deploy",
                    "urn:mfa", List.of("mfa"),
                    Instant.now().minusSeconds(90000), null);
            assertThat(staleMfa.satisfied()).isFalse();
            assertThat(access.evaluateStepUpPolicyChange(tenant,
                    "pwd", List.of("pwd"), Instant.now()).satisfied())
                    .isFalse();
            assertThat(access.evaluateStepUpPolicyChange(tenant,
                    "urn:mfa", List.of("mfa"), Instant.now())
                    .satisfied()).isTrue();
            // Extreme auth_time values do not overflow either.
            assertThat(access.evaluateStepUp(tenant, "deploy",
                    "urn:mfa", List.of("mfa"), Instant.MAX, null)
                    .satisfied()).isTrue();
            assertThat(access.evaluateStepUp(tenant, "deploy",
                    "urn:mfa", List.of("mfa"), Instant.MIN, null)
                    .satisfied()).isFalse();

            // The QA2 500 path: pwd PUT disabling the legacy
            // Long.MAX policy is 403 + exactly one audit, not 500.
            int trailBefore = identityTrail(tenant).size();
            int failureBefore = auditCount(tenant, "identity.",
                    "FAILURE");
            MvcResult denied = putPolicy(tenant, "admin",
                    strong(false), pwd(tenant));
            assertStepUpDenied(denied);
            assertThat(identityTrail(tenant).size())
                    .isEqualTo(trailBefore + 1);
            assertThat(identityTrail(tenant).get(0).path("action")
                    .asText()).isEqualTo("STEP_UP_POLICY_REJECTED");
            assertThat(auditCount(tenant, "identity.", "FAILURE"))
                    .isEqualTo(failureBefore + 1);
            JsonNode policy = readPolicy(tenant);
            assertThat(policy.path("enabled").asBoolean()).isTrue();
            assertThat(policy.path("maxAuthAgeSeconds").asLong())
                    .isEqualTo(Long.MAX_VALUE);

            // Repair path stays open: lowering to 900 strengthens,
            // so even a pwd admin may fix the legacy row.
            MvcResult repaired = putPolicy(tenant, "admin",
                    strong(true), pwd(tenant));
            assertThat(repaired.getResponse().getStatus())
                    .as("body=%s",
                            repaired.getResponse().getContentAsString())
                    .isEqualTo(200);
            assertThat(readPolicy(tenant).path("maxAuthAgeSeconds")
                    .asLong()).isEqualTo(900L);
        } finally {
            seed(tenant, false, List.of(), null);
        }
    }
}
