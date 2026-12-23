package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.text.Normalizer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * F-5-12 regression (S1): a deadline override must not be decidable
 * by its requester under a case/whitespace/Unicode variant, a clock
 * carries at most one pending override, and the system principal
 * cannot approve its own request by omitting the user header.
 * Instants mirror SlaMultilevelTest: 2026-12-14 is a Monday,
 * 01:00Z = 08:00 Asia/Ho_Chi_Minh.
 */
@SpringBootTest
class SlaOverrideSelfApprovalTest {

    private static final String BASE = "/api/sla/multilevel";
    private static final String MON_08 = "2026-12-14T01:00:00Z";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    /** Null user/tenant/groups means the header is not sent at all. */
    private JsonNode call(String tenant, String user, String method,
                          String path, String body, int expectedStatus)
            throws Exception {
        var request = "GET".equals(method) ? get(path) : post(path);
        if (user != null) {
            request.header("X-User", user);
        }
        if (tenant != null) {
            request.header("X-Tenant", tenant);
            request.header("X-Groups", "access-slas");
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        String response = mockMvc.perform(request)
                .andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsString();
        return response.isBlank() ? null : mapper.readTree(response);
    }

    private long createClock(String tenant, String user, String subject)
            throws Exception {
        JsonNode clock = call(tenant, user, "POST", BASE + "/clocks", """
                {"subjectId":"%s","level":"CASE","scopeKey":"case",
                 "deadlineMinutes":540,"calendarPreset":"standard",
                 "timezone":"Asia/Ho_Chi_Minh","recipient":"lead",
                 "occurredAt":"%s"}
                """.formatted(subject, MON_08), 200);
        return clock.get("id").asLong();
    }

    /** S1b: expectedVersion is mandatory on override create/decide. */
    private long clockVersion(String tenant, String user, long clockId)
            throws Exception {
        return call(tenant, user, "GET", BASE + "/clocks/" + clockId,
                null, 200).get("version").asLong();
    }

    private JsonNode requestOverride(String tenant, String user,
                                     long clockId, int expectedStatus)
            throws Exception {
        return call(tenant, user, "POST",
                BASE + "/clocks/" + clockId + "/overrides",
                "{\"extensionBusinessMinutes\":60,\"reason\":\"complex\","
                        + "\"expectedVersion\":"
                        + clockVersion(tenant, user, clockId)
                        + ",\"occurredAt\":\"" + MON_08 + "\"}",
                expectedStatus);
    }

    @Test
    void caseAndWhitespaceVariantsCannotDecideOwnOverride()
            throws Exception {
        String tenant = "ml-s1-self-approve";
        long clockId = createClock(tenant, "olivia", "case-s1");
        JsonNode override = requestOverride(tenant, "olivia", clockId, 200);
        long overrideId = override.get("id").asLong();

        JsonNode refused = call(tenant, "OLIVIA", "POST",
                BASE + "/overrides/" + overrideId + "/approve", "{}", 403);
        assertThat(refused.get("errorCode").asString())
                .isEqualTo("SLA_ML_SELF_APPROVAL_FORBIDDEN");
        call(tenant, " olivia ", "POST",
                BASE + "/overrides/" + overrideId + "/approve", "{}", 403);
        // Rejecting your own request is self-deciding too.
        call(tenant, "oLiViA", "POST",
                BASE + "/overrides/" + overrideId + "/reject", "{}", 403);
        // Cross-tenant stays 404 before any SoD check, no existence leak.
        call("ml-s1-other-tenant", "OLIVIA", "POST",
                BASE + "/overrides/" + overrideId + "/approve", "{}", 404);

        // One pending per clock: a second request conflicts and
        // leaves exactly the original pending row.
        JsonNode conflict = requestOverride(tenant, "bob", clockId, 409);
        assertThat(conflict.get("errorCode").asString())
                .isEqualTo("SLA_ML_VERSION_CONFLICT");
        JsonNode overrides = call(tenant, "bob", "GET",
                BASE + "/clocks/" + clockId + "/overrides", null, 200);
        assertThat(overrides.size()).isEqualTo(1);
        assertThat(overrides.get(0).get("state").asString())
                .isEqualTo("PENDING");

        // A genuinely different approver still decides, exactly once.
        JsonNode approved = call(tenant, "bob", "POST",
                BASE + "/overrides/" + overrideId + "/approve",
                "{\"expectedVersion\":"
                        + clockVersion(tenant, "bob", clockId)
                        + ",\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        assertThat(approved.get("state").asString()).isEqualTo("APPROVED");
        call(tenant, "carol", "POST",
                BASE + "/overrides/" + overrideId + "/reject", "{}", 409);

        // Deciding released the pending slot: a new request is fine.
        JsonNode second = requestOverride(tenant, "olivia", clockId, 200);
        JsonNode rejected = call(tenant, "carol", "POST",
                BASE + "/overrides/" + second.get("id").asLong() + "/reject",
                "{\"expectedVersion\":"
                        + clockVersion(tenant, "carol", clockId) + "}", 200);
        assertThat(rejected.get("state").asString()).isEqualTo("REJECTED");
    }

    @Test
    void unicodeVariantCannotDecideOwnOverride() throws Exception {
        String tenant = "ml-s1-unicode";
        String requester = Normalizer.normalize("renée",
                Normalizer.Form.NFC);
        String variant = Normalizer.normalize("RENÉE",
                Normalizer.Form.NFD);
        long clockId = createClock(tenant, requester, "case-s1-unicode");
        JsonNode override = requestOverride(tenant, requester, clockId, 200);
        call(tenant, variant, "POST",
                BASE + "/overrides/" + override.get("id").asLong()
                        + "/approve",
                "{}", 403);
        call(tenant, "bob", "POST",
                BASE + "/overrides/" + override.get("id").asLong()
                        + "/approve",
                "{\"expectedVersion\":"
                        + clockVersion(tenant, "bob", clockId) + "}", 200);
    }

    @Test
    void systemCannotApproveItsOwnOverride() throws Exception {
        // P0 merge (DL-P0-03): an empty identity is never system, so
        // omitting every header is a plain 403, not a system call.
        call(null, null, "POST", BASE + "/clocks", """
                {"subjectId":"case-s1-system","level":"CASE",
                 "scopeKey":"case","deadlineMinutes":540,
                 "calendarPreset":"standard",
                 "timezone":"Asia/Ho_Chi_Minh","recipient":"lead",
                 "occurredAt":"%s"}
                """.formatted(MON_08), 403);
        // A declared "system" requester still cannot self-approve
        // under a case variant of the same principal (F-5-12).
        long clockId = createClock("default", "system", "case-s1-system");
        JsonNode override = requestOverride("default", "system",
                clockId, 200);
        long overrideId = override.get("id").asLong();
        assertThat(override.get("requestedBy").asString())
                .isEqualTo("system");
        call(null, null, "POST",
                BASE + "/overrides/" + overrideId + "/approve", "{}", 403);
        call("default", "SYSTEM", "POST",
                BASE + "/overrides/" + overrideId + "/approve", "{}", 403);
        JsonNode approved = call("default", "bob", "POST",
                BASE + "/overrides/" + overrideId + "/approve",
                "{\"expectedVersion\":"
                        + clockVersion("default", "bob", clockId) + "}", 200);
        assertThat(approved.get("state").asString()).isEqualTo("APPROVED");
    }
}
