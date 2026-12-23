package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * QA3-R1 regression pin: malformed JSON on the core SLA API answers
 * the freeze error contract — 400 {@code INVALID_REQUEST} from the
 * global {@code ApiErrorHandler} — not 422
 * {@code SLA_REQUEST_INVALID}.
 *
 * <p>Freeze carried a module-level
 * {@code HttpMessageNotReadableException} handler in
 * {@code SlaExceptionHandler} (422), but the global advice shadowed
 * it, so the observed contract was 400/{@code INVALID_REQUEST}.
 * After the refactor module split the advice order flipped and the
 * 422 handler became live with no decision log. The fix removes the
 * shadowed handler; these tests pin the restored contract on every
 * SLA controller without a controller-local handler, plus the
 * neighbouring framework-error mappings (wrong media type, wrong
 * method, bad parameter type) that share the global handler, and
 * the multilevel controller's unchanged controller-local 422
 * {@code SLA_ML_INVALID} contract.
 */
@SpringBootTest
class SlaMalformedJsonErrorContractTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String MALFORMED = "{not json";
    private static final String FREEZE_MESSAGE =
            "The request could not be read; check the values"
                    + " sent and try again";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private MockHttpServletRequestBuilder owner(
            MockHttpServletRequestBuilder builder) {
        return builder.header(USER, "olivia")
                .header(TENANT, "default")
                .header(GROUPS, "access-slas");
    }

    private void assertFreezeMalformed(
            MockHttpServletRequestBuilder builder) throws Exception {
        mockMvc.perform(owner(builder)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MALFORMED))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value(FREEZE_MESSAGE));
    }

    /** The exact QA-3 differential case. */
    @Test
    void malformedJsonOnCreateDefinitionMatchesFreeze()
            throws Exception {
        assertFreezeMalformed(post("/api/sla/definitions"));
    }

    /** Same handler family: every SLA controller that relied on the
     *  (shadowed) module advice in freeze. */
    @Test
    void malformedJsonOnOtherCoreSlaEndpointsMatchesFreeze()
            throws Exception {
        assertFreezeMalformed(put("/api/sla/definitions/some-key"));
        assertFreezeMalformed(
                post("/api/sla/definitions/some-key/validate"));
        assertFreezeMalformed(
                post("/api/sla/definitions/some-key/preview"));
        assertFreezeMalformed(post("/api/sla/holiday-calendars"));
        assertFreezeMalformed(
                post("/api/sla/holiday-calendars/some-key/import"));
        assertFreezeMalformed(
                post("/api/sla/escalation-templates/expand"));
        assertFreezeMalformed(post("/api/sla/operational-timeouts"));
    }

    /** Neighbouring framework errors on SLA routes keep the global
     *  contract they had in freeze. */
    @Test
    void frameworkErrorsOnSlaRoutesKeepGlobalContract()
            throws Exception {
        mockMvc.perform(owner(post("/api/sla/definitions"))
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.errorCode")
                        .value("INVALID_REQUEST"));
        mockMvc.perform(owner(request(HttpMethod.PATCH,
                        "/api/sla/definitions/some-key"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.errorCode")
                        .value("INVALID_REQUEST"));
        mockMvc.perform(owner(get("/api/sla/definitions/some-key")
                        .param("version", "abc")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("INVALID_REQUEST"));
    }

    /** Multilevel SLA is a different, unchanged contract: its
     *  controller-local handler wins in both trees. */
    @Test
    void multilevelMalformedJsonKeepsLocal422Contract()
            throws Exception {
        mockMvc.perform(owner(post("/api/sla/multilevel/clocks"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MALFORMED))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("SLA_ML_INVALID"));
        mockMvc.perform(owner(get("/api/sla/multilevel/clocks/abc")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode")
                        .value("SLA_ML_INVALID"));
    }
}
