package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * S1b regression: expectedVersion is mandatory on deadline-override
 * create and decide. Missing/blank (including no body at all) is
 * 422 SLA_ML_INVALID with no state change; a stale version stays
 * 409 SLA_ML_VERSION_CONFLICT; the clock's current version works.
 * Instants mirror SlaMultilevelTest: 2026-12-14 is a Monday,
 * 01:00Z = 08:00 Asia/Ho_Chi_Minh.
 */
@SpringBootTest
class SlaOverrideExpectedVersionTest {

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

    private JsonNode call(String tenant, String user, String method,
                          String path, String body, int expectedStatus)
            throws Exception {
        var request = "GET".equals(method) ? get(path) : post(path);
        request.header("X-User", user)
                .header("X-Tenant", tenant)
                .header("X-Groups", "access-slas");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        String response = mockMvc.perform(request)
                .andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsString();
        return response.isBlank() ? null : mapper.readTree(response);
    }

    private JsonNode createClock(String tenant, String subject)
            throws Exception {
        return call(tenant, "alice", "POST", BASE + "/clocks", """
                {"subjectId":"%s","level":"CASE","scopeKey":"case",
                 "deadlineMinutes":540,"calendarPreset":"standard",
                 "timezone":"Asia/Ho_Chi_Minh","recipient":"lead",
                 "occurredAt":"%s"}
                """.formatted(subject, MON_08), 200);
    }

    @Test
    void createOverrideRequiresCurrentVersion() throws Exception {
        String tenant = "ml-s1b-create";
        JsonNode clock = createClock(tenant, "case-s1b-create");
        long clockId = clock.get("id").asLong();
        String path = BASE + "/clocks/" + clockId + "/overrides";
        String fields = "\"extensionBusinessMinutes\":60,"
                + "\"reason\":\"complex\",\"occurredAt\":\"" + MON_08 + "\"";

        // Missing (incl. no body at all), blank, null and non-numeric
        // expectedVersion: 422, nothing created.
        for (String body : new String[] {
                null,
                "{" + fields + "}",
                "{" + fields + ",\"expectedVersion\":\"\"}",
                "{" + fields + ",\"expectedVersion\":\"  \"}",
                "{" + fields + ",\"expectedVersion\":null}",
                "{" + fields + ",\"expectedVersion\":\"abc\"}"}) {
            JsonNode refused = call(tenant, "alice", "POST", path, body, 422);
            assertThat(refused.get("errorCode").asString())
                    .isEqualTo("SLA_ML_INVALID");
        }
        JsonNode none = call(tenant, "alice", "GET", path, null, 200);
        assertThat(none.size()).isZero();

        // Stale version stays a 409 conflict, still nothing created.
        JsonNode stale = call(tenant, "alice", "POST", path,
                "{" + fields + ",\"expectedVersion\":99}", 409);
        assertThat(stale.get("errorCode").asString())
                .isEqualTo("SLA_ML_VERSION_CONFLICT");
        assertThat(call(tenant, "alice", "GET", path, null, 200).size())
                .isZero();

        // The current version creates the pending override.
        JsonNode created = call(tenant, "alice", "POST", path,
                "{" + fields + ",\"expectedVersion\":"
                        + clock.get("version").asLong() + "}", 200);
        assertThat(created.get("state").asString()).isEqualTo("PENDING");
    }

    @Test
    void decideOverrideRequiresCurrentVersion() throws Exception {
        String tenant = "ml-s1b-decide";
        JsonNode clock = createClock(tenant, "case-s1b-decide");
        long clockId = clock.get("id").asLong();
        long version = clock.get("version").asLong();
        JsonNode override = call(tenant, "alice", "POST",
                BASE + "/clocks/" + clockId + "/overrides",
                "{\"extensionBusinessMinutes\":60,\"reason\":\"complex\","
                        + "\"expectedVersion\":" + version
                        + ",\"occurredAt\":\"" + MON_08 + "\"}", 200);
        long overrideId = override.get("id").asLong();
        String approve = BASE + "/overrides/" + overrideId + "/approve";
        String reject = BASE + "/overrides/" + overrideId + "/reject";

        // Missing (incl. no body at all) and blank: 422 on both verbs,
        // override stays pending, deadline untouched.
        for (String[] attempt : new String[][] {
                {approve, "{}"}, {approve, null},
                {approve, "{\"expectedVersion\":\"\"}"},
                {reject, "{}"}, {reject, null}}) {
            JsonNode refused = call(tenant, "bob", "POST",
                    attempt[0], attempt[1], 422);
            assertThat(refused.get("errorCode").asString())
                    .isEqualTo("SLA_ML_INVALID");
        }
        // Stale version stays 409 on both verbs.
        for (String verb : new String[] {approve, reject}) {
            JsonNode stale = call(tenant, "bob", "POST", verb,
                    "{\"expectedVersion\":99}", 409);
            assertThat(stale.get("errorCode").asString())
                    .isEqualTo("SLA_ML_VERSION_CONFLICT");
        }

        JsonNode pending = call(tenant, "bob", "GET",
                BASE + "/clocks/" + clockId + "/overrides", null, 200);
        assertThat(pending.size()).isEqualTo(1);
        assertThat(pending.get(0).get("state").asString())
                .isEqualTo("PENDING");
        JsonNode unchanged = call(tenant, "bob", "GET",
                BASE + "/clocks/" + clockId, null, 200);
        assertThat(unchanged.get("deadlineAt").asString())
                .isEqualTo(clock.get("deadlineAt").asString());
        assertThat(unchanged.get("version").asLong()).isEqualTo(version);

        // Current version decides.
        JsonNode approved = call(tenant, "bob", "POST", approve,
                "{\"expectedVersion\":" + version
                        + ",\"occurredAt\":\"2026-12-14T02:00:00Z\"}", 200);
        assertThat(approved.get("state").asString()).isEqualTo("APPROVED");
    }
}
