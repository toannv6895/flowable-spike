package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-2 DMN dev round 2 regression test for the voted finding
 * dmn-regression-adversarial-1: a blank or whitespace-padded string
 * in a required input column must fail closed (invalidInput, no
 * result) instead of slipping past a {@code != "HIGH"} rule into
 * APPROVE, and a padded numeric string must carry invalidInput
 * instead of a bare noResult.
 */
@SpringBootTest
class DmnDevWave2Round2Test {

    private static final String GROUPS =
            "access-modeling-write,access-design,access-forms";
    private static final String KEY = "armyDmnDevRound2";
    private static final String CONTENT = """
            {"hitPolicy":"FIRST",
             "inputs":[
               {"id":"in1","label":"Salary","expression":"salary",
                "typeRef":"number"},
               {"id":"in2","label":"Risk tier","expression":"riskTier",
                "typeRef":"string"}],
             "outputs":[{"id":"out1","label":"Decision",
                "name":"decision","typeRef":"string"}],
             "rules":[
               {"id":"ruleApprove",
                "inputEntries":[">= 1000","!= \\"HIGH\\""],
                "outputEntries":["\\"APPROVE\\""]},
               {"id":"ruleManual",
                "inputEntries":["-","-"],
                "outputEntries":["\\"MANUAL_REVIEW\\""]}]}""";
    private static final String XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
              id="defs" name="D" namespace="http://example/dmn">
              <decision id="armyDmnDevRound2" name="D">
                <decisionTable id="table" hitPolicy="FIRST">
                  <input id="in1" label="Salary">
                    <inputExpression id="ie1" typeRef="number">
                      <text>salary</text></inputExpression></input>
                  <input id="in2" label="Risk tier">
                    <inputExpression id="ie2" typeRef="string">
                      <text>riskTier</text></inputExpression></input>
                  <output id="out1" label="Decision" name="decision"
                    typeRef="string"/>
                  <rule id="ruleApprove">
                    <inputEntry id="r1ie1"><text>&gt;= 1000</text></inputEntry>
                    <inputEntry id="r1ie2"><text>!= "HIGH"</text></inputEntry>
                    <outputEntry id="r1oe1"><text>"APPROVE"</text></outputEntry>
                  </rule>
                  <rule id="ruleManual">
                    <inputEntry id="r2ie1"><text>-</text></inputEntry>
                    <inputEntry id="r2ie2"><text>-</text></inputEntry>
                    <outputEntry id="r2oe1">
                      <text>"MANUAL_REVIEW"</text></outputEntry>
                  </rule>
                </decisionTable>
              </decision>
            </definitions>""";

    @Autowired private WebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private String tenant;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        tenant = "army-dmn-dev-r2-" + System.nanoTime();
        String body = "{\"type\":\"dmn\",\"key\":\"" + KEY
                + "\",\"name\":\"" + KEY + "\",\"content\":" + CONTENT
                + ",\"xml\":" + mapper.writeValueAsString(XML)
                + ",\"expectedVersion\":0}";
        mvc.perform(as(post("/api/modeling/definitions"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder as(
            MockHttpServletRequestBuilder builder) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", GROUPS);
    }

    private JsonNode evaluate(String variables) throws Exception {
        MvcResult result = mvc.perform(as(post(
                        "/api/modeling/definitions/dmn/" + KEY
                                + "/evaluate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":" + variables + "}"))
                .andExpect(status().isOk()).andReturn();
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    private void assertBlocked(String variables, String warning)
            throws Exception {
        JsonNode result = evaluate(variables);
        assertThat(result.path("results").size())
                .as("results for %s", variables).isZero();
        assertThat(result.path("warnings").toString())
                .as("warnings for %s", variables)
                .contains(warning)
                .contains("noResult:" + KEY);
    }

    @Test
    void blankOrPaddedRequiredStringFailsClosed() throws Exception {
        // Sanity both directions: the table itself still works.
        assertThat(evaluate("{\"salary\":5000,\"riskTier\":\"LOW\"}")
                .path("result").path("decision").asText())
                .isEqualTo("APPROVE");
        assertThat(evaluate("{\"salary\":5000,\"riskTier\":\"HIGH\"}")
                .path("result").path("decision").asText())
                .isEqualTo("MANUAL_REVIEW");
        // Blank string is not a value: never APPROVE.
        assertBlocked("{\"salary\":5000,\"riskTier\":\"\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"   \"}",
                "invalidInput:riskTier");
        // Padding must not slip past the != "HIGH" comparison.
        assertBlocked("{\"salary\":5000,\"riskTier\":\" HIGH \"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"LOW \"}",
                "invalidInput:riskTier");
    }

    @Test
    void paddedNumericStringIsInvalidInput() throws Exception {
        // Plain numeric string stays accepted (round-1 behaviour).
        assertThat(evaluate("{\"salary\":\"5000\",\"riskTier\":\"LOW\"}")
                .path("result").path("decision").asText())
                .isEqualTo("APPROVE");
        assertBlocked("{\"salary\":\" 5000 \",\"riskTier\":\"LOW\"}",
                "invalidInput:salary");
        assertBlocked("{\"salary\":\"\",\"riskTier\":\"LOW\"}",
                "invalidInput:salary");
        assertBlocked("{\"salary\":\"   \",\"riskTier\":\"LOW\"}",
                "invalidInput:salary");
    }

    @Test
    void unicodeBlankOrPaddedRequiredStringFailsClosed()
            throws Exception {
        // Representative + boundary of the same blank/padding class:
        // Unicode whitespace (NBSP, em-space, narrow NBSP, ideographic
        // space) and invisible format chars (ZWSP, BOM) at the edges
        // look blank to a person pasting real data, so they must not
        // slip past != "HIGH" into APPROVE (retest-2 reopen 2/3).
        assertBlocked("{\"salary\":5000,\"riskTier\":\"\\u00a0HIGH\\u00a0\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"\\u2003HIGH\\u2003\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"\\u00a0\\u00a0\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"\\u200b\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"\\u200bHIGH\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"\\ufeffHIGH\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"HIGH\\u202f\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":5000,\"riskTier\":\"\\u3000LOW\"}",
                "invalidInput:riskTier");
        assertBlocked("{\"salary\":\"\\u00a05000\",\"riskTier\":\"LOW\"}",
                "invalidInput:salary");
        // Just inside the boundary: internal space is a real value.
        assertThat(evaluate("{\"salary\":5000,\"riskTier\":\"LOW RISK\"}")
                .path("result").path("decision").asText())
                .isEqualTo("APPROVE");
    }
}
