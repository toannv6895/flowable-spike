package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
 * Wave-2 DMN dev round 1 regression tests for the voted findings
 * dmn-qa-adversarial-1/2/4/5/6/7/8/9/11 and dmn-qa-ui-2:
 * validate ⇔ deployable, fresh evaluate after save, outputValues,
 * audit-scope verification, decisionService version/cycle/duplicate
 * gates and the fresh-tenant seed.
 */
@SpringBootTest
class DmnDevWave2Round1Test {

    private static final String GROUPS =
            "access-modeling-write,access-design,access-forms";

    @Autowired private WebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private String tenant;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        tenant = "army-dmn-dev-" + System.nanoTime();
    }

    private MockHttpServletRequestBuilder as(
            MockHttpServletRequestBuilder builder) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", GROUPS);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    /** One-input/one-output table content + matching XML. */
    private String content(String hitPolicy, String outputValues,
                           String[][] rules) {
        StringBuilder ruleJson = new StringBuilder();
        for (int i = 0; i < rules.length; i++) {
            if (i > 0) {
                ruleJson.append(',');
            }
            ruleJson.append("{\"id\":\"r").append(i + 1)
                    .append("\",\"inputEntries\":[\"")
                    .append(escape(rules[i][0]))
                    .append("\"],\"outputEntries\":[\"")
                    .append(escape(rules[i][1])).append("\"]}");
        }
        return "{\"hitPolicy\":\"" + hitPolicy + "\","
                + "\"inputs\":[{\"id\":\"in1\",\"label\":\"Salary\","
                + "\"expression\":\"salary\",\"typeRef\":\"number\"}],"
                + "\"outputs\":[{\"id\":\"out1\",\"label\":\"Decision\","
                + "\"name\":\"decision\",\"typeRef\":\"string\""
                + (outputValues == null ? ""
                        : ",\"outputValues\":[" + outputValues + "]")
                + "}],\"rules\":[" + ruleJson + "]}";
    }

    private String xml(String key, String hitPolicy, String outputValues,
                       String[][] rules) {
        StringBuilder ruleXml = new StringBuilder();
        for (int i = 0; i < rules.length; i++) {
            ruleXml.append("<rule id=\"r").append(i + 1)
                    .append("\"><inputEntry id=\"ie").append(i + 1)
                    .append("\"><text>").append(xmlEscape(rules[i][0]))
                    .append("</text></inputEntry>")
                    .append("<outputEntry id=\"oe").append(i + 1)
                    .append("\"><text>").append(xmlEscape(rules[i][1]))
                    .append("</text></outputEntry></rule>");
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions xmlns=\"https://www.omg.org/spec/DMN/"
                + "20191111/MODEL/\" id=\"defs\" name=\"D\" "
                + "namespace=\"http://example/dmn\">"
                + "<decision id=\"" + key + "\" name=\"D\">"
                + "<decisionTable id=\"table\" hitPolicy=\"" + hitPolicy
                + "\"><input id=\"in1\" label=\"Salary\">"
                + "<inputExpression id=\"ie\" typeRef=\"number\">"
                + "<text>salary</text></inputExpression></input>"
                + "<output id=\"out1\" label=\"Decision\" "
                + "name=\"decision\" typeRef=\"string\""
                + (outputValues == null ? "/>"
                        : "><outputValues><text>"
                                + xmlEscape(outputValues.replace(
                                        "\\\"", "\""))
                                + "</text></outputValues></output>")
                + ruleXml + "</decisionTable></decision></definitions>";
    }

    private String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private String xmlEscape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    private JsonNode save(String key, String content, String xml,
                          int expectedVersion) throws Exception {
        String body = "{\"type\":\"dmn\",\"key\":\"" + key
                + "\",\"name\":\"" + key + "\",\"content\":" + content
                + ",\"xml\":" + mapper.writeValueAsString(xml)
                + ",\"expectedVersion\":" + expectedVersion + "}";
        return json(mvc.perform(as(post("/api/modeling/definitions"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk()).andReturn());
    }

    private JsonNode validate(String key, String content, String xml)
            throws Exception {
        String body = "{\"content\":" + content + ",\"xml\":"
                + mapper.writeValueAsString(xml) + "}";
        return json(mvc.perform(as(post("/api/modeling/definitions/dmn/"
                        + key + "/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk()).andReturn());
    }

    private JsonNode evaluate(String key, String variables)
            throws Exception {
        return json(mvc.perform(as(post("/api/modeling/definitions/dmn/"
                        + key + "/evaluate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":" + variables + "}"))
                .andExpect(status().isOk()).andReturn());
    }

    @Test
    void validateCatchesBadExpressionDivergenceAndIdMismatch()
            throws Exception {
        String[][] good = {{">= 1000", "\"APPROVE\""}, {"-", "\"MANUAL\""}};
        String[][] bad = {{">>== 1000 (((", "\"APPROVE\""},
                {"-", "\"MANUAL\""}};
        // Bad expression in both content and XML.
        JsonNode badExpr = validate("armyDmnBad",
                content("FIRST", null, bad),
                xml("armyDmnBad", "FIRST", null, bad));
        assertThat(badExpr.path("valid").asBoolean()).isFalse();
        // Content/XML divergence.
        String[][] other = {{">= 1000", "\"REJECT\""}, {"-", "\"MANUAL\""}};
        JsonNode diverge = validate("armyDmnDiverge",
                content("FIRST", null, other),
                xml("armyDmnDiverge", "FIRST", null, good));
        assertThat(diverge.path("valid").asBoolean()).isFalse();
        // Decision id != key is an error, not a warning.
        JsonNode mismatch = validate("armyDmnKey",
                content("FIRST", null, good),
                xml("someOtherId", "FIRST", null, good));
        assertThat(mismatch.path("valid").asBoolean()).isFalse();
        // Content-only compiles to XML on the server (fresh-vote
        // dmn-qa-runtime-1), so it validates like the saved model;
        // XML-only is valid too.
        assertThat(validate("armyDmnContentOnlyValidate",
                content("FIRST", null, good), "")
                .path("valid").asBoolean()).isTrue();
        assertThat(validate("armyDmnXmlOnly", "{}",
                xml("armyDmnXmlOnly", "FIRST", null, good))
                .path("valid").asBoolean()).isTrue();
        // Decision without a table.
        String notable = "<?xml version=\"1.0\"?><definitions "
                + "xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\" "
                + "id=\"d\" name=\"D\" namespace=\"http://example/dmn\">"
                + "<decision id=\"armyDmnNoTable\" name=\"D\"/>"
                + "</definitions>";
        assertThat(validate("armyDmnNoTable", "{}", notable)
                .path("valid").asBoolean()).isFalse();
    }

    @Test
    void priorityNeedsOutputValuesAndThenEvaluatesHighest()
            throws Exception {
        String[][] rules = {{">= 1000", "\"LOW\""},
                {">= 1000", "\"HIGH\""}, {"-", "\"MANUAL\""}};
        assertThat(validate("armyDmnPriority",
                content("PRIORITY", null, rules),
                xml("armyDmnPriority", "PRIORITY", null, rules))
                .path("valid").asBoolean()).isFalse();
        String values = "\"\\\"HIGH\\\"\",\"\\\"LOW\\\"\","
                + "\"\\\"MANUAL\\\"\"";
        save("armyDmnPriority", content("PRIORITY", values, rules),
                xml("armyDmnPriority", "PRIORITY",
                        "\"HIGH\", \"LOW\", \"MANUAL\"", rules), 0);
        JsonNode result = evaluate("armyDmnPriority",
                "{\"salary\":5000}");
        assertThat(result.path("result").path("decision").asText())
                .isEqualTo("HIGH");
    }

    @Test
    void deployInvalidIs422WithHumanMessage() throws Exception {
        String[][] bad = {{">>== 1000 (((", "\"APPROVE\""}};
        save("armyDmnDeployBad", content("FIRST", null, bad),
                xml("armyDmnDeployBad", "FIRST", null, bad), 0);
        MvcResult result = mvc.perform(as(post(
                        "/api/modeling/definitions/dmn/"
                                + "armyDmnDeployBad/deploy"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableEntity()).andReturn();
        String message = json(result).path("message").asText();
        assertThat(message).doesNotContain("Exception");
    }

    @Test
    void evaluateAfterSaveRunsLatestVersion() throws Exception {
        String[][] v1 = {{">= 1000", "\"V1\""}, {"-", "\"MANUAL\""}};
        String[][] v2 = {{">= 1000", "\"V2\""}, {"-", "\"MANUAL\""}};
        String[][] v3 = {{">= 1000", "\"V3\""}, {"-", "\"MANUAL\""}};
        save("armyDmnStale", content("FIRST", null, v1),
                xml("armyDmnStale", "FIRST", null, v1), 0);
        assertThat(evaluate("armyDmnStale", "{\"salary\":5000}")
                .path("result").path("decision").asText()).isEqualTo("V1");
        save("armyDmnStale", content("FIRST", null, v2),
                xml("armyDmnStale", "FIRST", null, v2), 1);
        // No explicit deploy: evaluate must not run the stale copy.
        assertThat(evaluate("armyDmnStale", "{\"salary\":5000}")
                .path("result").path("decision").asText()).isEqualTo("V2");
        // Same through a decision service.
        mvc.perform(as(put("/api/platform-api/decision-service-models/"
                        + "armyDmnStaleSvc"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Svc\",\"outputDecisions\":"
                                + "[{\"decisionKey\":\"armyDmnStale\"}]}"))
                .andExpect(status().isOk());
        save("armyDmnStale", content("FIRST", null, v3),
                xml("armyDmnStale", "FIRST", null, v3), 2);
        JsonNode service = json(mvc.perform(as(post(
                        "/api/platform-api/decision-service-models/"
                                + "armyDmnStaleSvc/evaluate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000}}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(service.path("outputs").path("decision").asText())
                .isEqualTo("V3");
    }

    @Test
    void emptyEvaluateCarriesWarnings() throws Exception {
        String[][] rules = {{">= 1000", "\"APPROVE\""},
                {"-", "\"MANUAL\""}};
        save("armyDmnEmpty", content("FIRST", null, rules),
                xml("armyDmnEmpty", "FIRST", null, rules), 0);
        JsonNode empty = evaluate("armyDmnEmpty", "{}");
        assertThat(empty.path("warnings").toString())
                .contains("missingInput:salary");
        JsonNode invalid = evaluate("armyDmnEmpty",
                "{\"salary\":\"abc\"}");
        assertThat(invalid.path("warnings").toString())
                .contains("invalidInput:salary");
        // UNIQUE overlap is distinguishable from no match.
        String[][] overlap = {{">= 1000", "\"A\""}, {">= 1000", "\"B\""}};
        save("armyDmnUnique", content("UNIQUE", null, overlap),
                xml("armyDmnUnique", "UNIQUE", null, overlap), 0);
        JsonNode unique = evaluate("armyDmnUnique", "{\"salary\":5000}");
        assertThat(unique.path("results").size()).isZero();
        assertThat(unique.path("warnings").toString())
                .contains("hitPolicyViolation:UNIQUE");
    }

    @Test
    void decisionServicePutVersionCycleDuplicateAndScope()
            throws Exception {
        String[][] rules = {{">= 1000", "\"APPROVE\""},
                {"-", "\"MANUAL\""}};
        save("armyDmnSvcTable", content("FIRST", null, rules),
                xml("armyDmnSvcTable", "FIRST", null, rules), 0);
        String body = "{\"name\":\"Svc\",\"outputDecisions\":"
                + "[{\"decisionKey\":\"armyDmnSvcTable\"}]}";
        mvc.perform(as(put("/api/platform-api/decision-service-models/"
                        + "armyDmnSvc"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
        // Overwrite without expectedVersion: 409, not silent.
        mvc.perform(as(put("/api/platform-api/decision-service-models/"
                        + "armyDmnSvc"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());
        mvc.perform(as(put("/api/platform-api/decision-service-models/"
                        + "armyDmnSvc"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Svc2\",\"expectedVersion\":1,"
                                + "\"outputDecisions\":[{\"decisionKey\":"
                                + "\"armyDmnSvcTable\"}]}"))
                .andExpect(status().isOk());
        // Duplicate entry rejected at PUT.
        mvc.perform(as(put("/api/platform-api/decision-service-models/"
                        + "armyDmnDupSvc"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Dup\",\"outputDecisions\":["
                                + "{\"decisionKey\":\"armyDmnSvcTable\"},"
                                + "{\"decisionKey\":\"armyDmnSvcTable\"}]}"))
                .andExpect(status().isUnprocessableEntity());
        // Forged audit scope rejected before recording.
        mvc.perform(as(post("/api/platform-api/decision-service-models/"
                        + "armyDmnSvc/evaluate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000},"
                                + "\"processInstanceId\":"
                                + "\"army-dmn-fake-process\","
                                + "\"taskId\":\"fake-task\"}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void freshTenantSeedServiceIsPresentAndNotBroken() throws Exception {
        // EXP-W5-5: the loanDecision DMN + loanDecisionService seeds
        // materialise per tenant, so a fresh tenant lists the seed
        // service AND it evaluates (the old expectation -- no seed
        // service at all -- predates per-tenant seeding; a listed
        // service whose DMN is missing would be the broken state).
        JsonNode list = json(mvc.perform(as(get(
                        "/api/platform-api/decision-service-models")))
                .andExpect(status().isOk()).andReturn());
        assertThat(list.toString()).contains("loanDecisionService");
        JsonNode evaluated = json(mvc.perform(as(post(
                        "/api/platform-api/decision-service-models/"
                        + "loanDecisionService/evaluate"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\":{\"amount\":2000,"
                        + "\"riskTier\":\"LOW\"}}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(evaluated.path("outputs").path("decision").asText())
                .isEqualTo("APPROVE");
        assertThat(evaluated.path("outputs").path("approved")
                .asBoolean()).isTrue();
    }
}
