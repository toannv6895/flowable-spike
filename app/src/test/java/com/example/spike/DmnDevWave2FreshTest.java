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
 * Wave-2 DMN fresh-scan regression tests (dmn-qa-ui-1/2,
 * dmn-qa-adversarial-1/2/3): validate reports each problem once,
 * empty/SpEL/divide-by-zero entries are rejected, missing or
 * wrong-typed inputs never approve, and deploying/evaluating an
 * unchanged model mints no new deployment version.
 */
@SpringBootTest
class DmnDevWave2FreshTest {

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

    private JsonNode deploy(String key) throws Exception {
        return json(mvc.perform(as(post(
                        "/api/modeling/definitions/dmn/" + key + "/deploy"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk()).andReturn());
    }

    /** Two-input loan-like table: salary + riskTier -> decision. */
    private String loanContent(String salaryEntry, String riskEntry) {
        return "{\"hitPolicy\":\"FIRST\",\"inputs\":["
                + "{\"id\":\"in1\",\"label\":\"Salary\","
                + "\"expression\":\"salary\",\"typeRef\":\"number\"},"
                + "{\"id\":\"in2\",\"label\":\"Risk Tier\","
                + "\"expression\":\"riskTier\",\"typeRef\":\"string\"}],"
                + "\"outputs\":[{\"id\":\"out1\",\"label\":\"Decision\","
                + "\"name\":\"decision\",\"typeRef\":\"string\"}],"
                + "\"rules\":[{\"id\":\"r1\",\"inputEntries\":[\""
                + escape(salaryEntry) + "\",\"" + escape(riskEntry)
                + "\"],\"outputEntries\":[\"\\\"APPROVE\\\"\"]},"
                + "{\"id\":\"r2\",\"inputEntries\":[\"-\",\"-\"],"
                + "\"outputEntries\":[\"\\\"MANUAL\\\"\"]}]}";
    }

    private String loanXml(String key, String salaryEntry,
                           String riskEntry) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions xmlns=\"https://www.omg.org/spec/DMN/"
                + "20191111/MODEL/\" id=\"defs\" name=\"D\" "
                + "namespace=\"http://example/dmn\">"
                + "<decision id=\"" + key + "\" name=\"D\">"
                + "<decisionTable id=\"table\" hitPolicy=\"FIRST\">"
                + "<input id=\"in1\" label=\"Salary\">"
                + "<inputExpression id=\"ie1\" typeRef=\"number\">"
                + "<text>salary</text></inputExpression></input>"
                + "<input id=\"in2\" label=\"Risk Tier\">"
                + "<inputExpression id=\"ie2\" typeRef=\"string\">"
                + "<text>riskTier</text></inputExpression></input>"
                + "<output id=\"out1\" label=\"Decision\" "
                + "name=\"decision\" typeRef=\"string\"/>"
                + "<rule id=\"r1\"><inputEntry id=\"a1\"><text>"
                + xmlEscape(salaryEntry) + "</text></inputEntry>"
                + "<inputEntry id=\"a2\"><text>" + xmlEscape(riskEntry)
                + "</text></inputEntry><outputEntry id=\"o1\">"
                + "<text>\"APPROVE\"</text></outputEntry></rule>"
                + "<rule id=\"r2\"><inputEntry id=\"b1\"><text>-</text>"
                + "</inputEntry><inputEntry id=\"b2\"><text>-</text>"
                + "</inputEntry><outputEntry id=\"o2\">"
                + "<text>\"MANUAL\"</text></outputEntry></rule>"
                + "</decisionTable></decision></definitions>";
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
    void validateReportsEachProblemOnce() throws Exception {
        String[][] bad = {{">>== 1000 (((", "\"APPROVE\""},
                {"-", "\"MANUAL\""}};
        JsonNode result = validate("armyDmnFreshBad",
                content("FIRST", null, bad),
                xml("armyDmnFreshBad", "FIRST", null, bad));
        assertThat(result.path("valid").asBoolean()).isFalse();
        assertThat(result.path("problems").size()).isEqualTo(1);
    }

    @Test
    void emptySpelAndDivideByZeroEntriesAreInvalid() throws Exception {
        for (String entry : new String[] {"", "   ",
                "T(java.lang.System).getProperty('os.name')",
                ">= 1000/0"}) {
            JsonNode result = validate("armyDmnFreshEntry",
                    loanContent(entry, "!= \"HIGH\""),
                    loanXml("armyDmnFreshEntry", entry, "!= \"HIGH\""));
            assertThat(result.path("valid").asBoolean())
                    .as("entry <%s>", entry).isFalse();
        }
        JsonNode good = validate("armyDmnFreshEntry",
                loanContent(">= 1000", "!= \"HIGH\""),
                loanXml("armyDmnFreshEntry", ">= 1000",
                        "!= \"HIGH\""));
        assertThat(good.path("valid").asBoolean()).isTrue();
    }

    @Test
    void missingOrWrongTypedInputNeverApproves() throws Exception {
        save("armyDmnFreshLoan",
                loanContent(">= 1000", "!= \"HIGH\""),
                loanXml("armyDmnFreshLoan", ">= 1000",
                        "!= \"HIGH\""), 0);
        JsonNode ok = evaluate("armyDmnFreshLoan",
                "{\"salary\":5000,\"riskTier\":\"LOW\"}");
        assertThat(ok.path("result").path("decision").asText())
                .isEqualTo("APPROVE");
        for (String variables : new String[] {
                "{\"salary\":5000}",
                "{\"salary\":5000,\"riskTier\":null}",
                "{\"salary\":5000,\"riskTier\":true}",
                "{\"salary\":5000,\"riskTier\":[\"LOW\"]}",
                "{\"salary\":5000,\"riskTier\":123}",
                "{\"riskTier\":\"LOW\"}",
                "{\"salary\":null,\"riskTier\":\"LOW\"}"}) {
            JsonNode result = evaluate("armyDmnFreshLoan", variables);
            assertThat(result.path("result").isNull()
                    || result.path("result").isMissingNode())
                    .as("variables %s", variables).isTrue();
            assertThat(result.path("warnings").toString())
                    .contains("noResult");
        }
    }

    @Test
    void deployAndEvaluateUnchangedMintNoNewVersion() throws Exception {
        save("armyDmnFreshDeploy",
                loanContent(">= 1000", "!= \"HIGH\""),
                loanXml("armyDmnFreshDeploy", ">= 1000",
                        "!= \"HIGH\""), 0);
        int first = deploy("armyDmnFreshDeploy").path("version").asInt();
        int second = deploy("armyDmnFreshDeploy").path("version").asInt();
        assertThat(second).isEqualTo(first);
        int eval1 = evaluate("armyDmnFreshDeploy",
                "{\"salary\":5000,\"riskTier\":\"LOW\"}")
                .path("deployedVersion").asInt();
        int eval2 = evaluate("armyDmnFreshDeploy",
                "{\"salary\":5000,\"riskTier\":\"LOW\"}")
                .path("deployedVersion").asInt();
        assertThat(eval1).isEqualTo(first);
        assertThat(eval2).isEqualTo(first);
    }
}
