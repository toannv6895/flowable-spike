package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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

/**
 * L58 seeded regression (Robert 31/12/2026): standalone form submit
 * with an Idempotency-Key — same key+payload replays the original
 * submission, same key+different payload is 409, no key keeps the
 * legacy behaviour (each call a new submission).
 */
@SpringBootTest
class RobertFormPageIdempotencyTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void duplicateSubmitSameKeyCreatesExactlyOne() throws Exception {
        String tenant = "rbfp-idem";
        mockMvc.perform(put("/api/forms/idemForm")
                        .header("X-User", "qa").header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"idemForm","name":"Idem","expectedVersion":0,
                                 "components":[{"id":"a","type":"number",
                                   "variable":"amount","label":"Amount"}],
                                 "outcomes":[{"value":"submit","primary":true}]}
                                """))
                .andExpect(status().isOk());

        String payload = "{\"outcome\":\"submit\","
                + "\"variables\":{\"amount\":21}}";
        String first = mockMvc.perform(post("/api/forms/idemForm/submit")
                        .header("X-User", "qa").header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.amount").value(21))
                .andReturn().getResponse().getContentAsString();
        // Retry / double-click: same key + payload = same submission.
        mockMvc.perform(post("/api/forms/idemForm/submit")
                        .header("X-User", "qa").header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submissionId").value(
                        submissionId(first)));
        // Same key, different payload = conflict, no second record.
        mockMvc.perform(post("/api/forms/idemForm/submit")
                        .header("X-User", "qa").header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"submit\","
                                + "\"variables\":{\"amount\":99}}"))
                .andExpect(status().isConflict());
    }

    @Test
    void replayStripsPermissionGroupVariablesAfterRevocation()
            throws Exception {
        // Integrator combo L11 (assurance) x L58 (formpage):
        // replay must not leak a permissionGroups variable to a
        // caller whose group was revoked after the first submit.
        String tenant = "rbfp-idem-perm";
        mockMvc.perform(put("/api/forms/idemPermForm")
                        .header("X-User", "qa").header("X-Tenant", tenant)
                        .header("X-Groups",
                                "access-forms,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"idemPermForm","name":"IdemPerm",
                                 "expectedVersion":0,
                                 "components":[
                                   {"id":"a","type":"number",
                                    "variable":"amount","label":"Amount"},
                                   {"id":"b","type":"number",
                                    "variable":"salary","label":"Salary",
                                    "permissionGroups":["managers"]}],
                                 "outcomes":[{"value":"submit",
                                              "primary":true}]}
                                """))
                .andExpect(status().isOk());
        String payload = "{\"outcome\":\"submit\","
                + "\"variables\":{\"amount\":21,\"salary\":900}}";
        mockMvc.perform(post("/api/forms/idemPermForm/submit")
                        .header("X-User", "qa").header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms,managers")
                        .header("Idempotency-Key", "key-perm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.salary").value(900));
        mockMvc.perform(post("/api/forms/idemPermForm/submit")
                        .header("X-User", "qa").header("X-Tenant", tenant)
                        .header("X-Groups", "access-forms")
                        .header("Idempotency-Key", "key-perm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variables.amount").value(21))
                .andExpect(jsonPath("$.variables.salary")
                        .doesNotExist());
    }

    private static int submissionId(String json) {
        int start = json.indexOf("\"submissionId\":")
                + "\"submissionId\":".length();
        int end = start;
        while (end < json.length()
                && Character.isDigit(json.charAt(end))) {
            end++;
        }
        return Integer.parseInt(json.substring(start, end));
    }
}
