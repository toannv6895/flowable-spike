package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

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
 * Wave-2 DMN fresh-vote dev round 1 regressions:
 * dmn-qa-runtime-1 (content-only save compiles XML, blank-XML
 * overwrite never wipes), dmn-qa-adversarial-1 (string numbers are
 * coerced), -2 (escape/null output entries fail validate),
 * -3 (admin passes the Work gate, human 403), -5 (cross-tenant
 * evaluate leaves no history row).
 */
@SpringBootTest
class DmnDevWave2FreshVoteTest {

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
        return as(builder, tenant, GROUPS);
    }

    private MockHttpServletRequestBuilder as(
            MockHttpServletRequestBuilder builder, String tenantId,
            String groups) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenantId)
                .header("X-Groups", groups);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(
                result.getResponse().getContentAsString());
    }

    /** salary:number -> decision:string, FIRST, two rules. */
    private String tableContent(String hitPolicy, String[][] rules)
            throws Exception {
        StringBuilder ruleJson = new StringBuilder();
        for (int i = 0; i < rules.length; i++) {
            if (i > 0) {
                ruleJson.append(',');
            }
            ruleJson.append("{\"id\":\"r").append(i + 1)
                    .append("\",\"inputEntries\":[")
                    .append(mapper.writeValueAsString(rules[i][0]))
                    .append("],\"outputEntries\":[")
                    .append(mapper.writeValueAsString(rules[i][1]))
                    .append("]}");
        }
        return "{\"hitPolicy\":\"" + hitPolicy + "\","
                + "\"inputs\":[{\"id\":\"in1\",\"label\":\"Salary\","
                + "\"expression\":\"salary\",\"typeRef\":\"number\"}],"
                + "\"outputs\":[{\"id\":\"out1\",\"label\":\"Decision\","
                + "\"name\":\"decision\",\"typeRef\":\"string\"}],"
                + "\"rules\":[" + ruleJson + "]}";
    }

    private String tableXml(String key, String hitPolicy,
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
                + "<inputExpression id=\"iexpr\" typeRef=\"number\">"
                + "<text>salary</text></inputExpression></input>"
                + "<output id=\"out1\" label=\"Decision\" "
                + "name=\"decision\" typeRef=\"string\"/>"
                + ruleXml + "</decisionTable></decision></definitions>";
    }

    private String xmlEscape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    private MvcResult saveRaw(String key, String content, String xml,
                              int expectedVersion) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "dmn");
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree(content));
        body.put("xml", xml);
        body.put("expectedVersion", expectedVersion);
        return mvc.perform(as(post("/api/modeling/definitions"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andReturn();
    }

    private JsonNode evaluate(String key, String variables)
            throws Exception {
        return json(mvc.perform(as(post(
                        "/api/modeling/definitions/dmn/" + key
                                + "/evaluate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":" + variables + "}"))
                .andExpect(status().isOk()).andReturn());
    }

    @Test
    void contentOnlySaveCompilesXmlAndBlankOverwriteKeepsWorking()
            throws Exception {
        String[][] rules = {{">= 1000", "\"APPROVE\""},
                {"-", "\"MANUAL\""}};
        String content = tableContent("FIRST", rules);
        // Save FIRST content with blank XML: 200 and a real artifact.
        MvcResult saved = saveRaw("armyDmnFvContentOnly", content, "", 0);
        assertThat(saved.getResponse().getStatus()).isEqualTo(200);
        JsonNode savedJson = json(saved);
        assertThat(savedJson.path("xml").asText())
                .contains("<decision id=\"armyDmnFvContentOnly\"")
                .contains("APPROVE");
        // Validate (stored) and deploy agree; evaluate both ways.
        JsonNode validate = json(mvc.perform(as(post(
                        "/api/modeling/definitions/dmn/"
                                + "armyDmnFvContentOnly/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(validate.path("valid").asBoolean()).isTrue();
        mvc.perform(as(post("/api/modeling/definitions/dmn/"
                        + "armyDmnFvContentOnly/deploy"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        assertThat(evaluate("armyDmnFvContentOnly", "{\"salary\":5000}")
                .path("result").path("decision").asText())
                .isEqualTo("APPROVE");
        assertThat(evaluate("armyDmnFvContentOnly", "{\"salary\":10}")
                .path("result").path("decision").asText())
                .isEqualTo("MANUAL");
        // Overwrite with the same content and blank XML must not wipe
        // the working artifact.
        MvcResult overwritten = saveRaw("armyDmnFvContentOnly", content,
                "", 1);
        assertThat(overwritten.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(overwritten).path("xml").asText()).isNotBlank();
        assertThat(evaluate("armyDmnFvContentOnly", "{\"salary\":5000}")
                .path("result").path("decision").asText())
                .isEqualTo("APPROVE");
        // Validate-before-save of content alone is valid too.
        Map<String, Object> validateBody = new LinkedHashMap<>();
        validateBody.put("content", mapper.readTree(content));
        validateBody.put("xml", "");
        JsonNode preValidate = json(mvc.perform(as(post(
                        "/api/modeling/definitions/dmn/"
                                + "armyDmnFvNotSavedYet/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(validateBody)))
                .andExpect(status().isOk()).andReturn());
        assertThat(preValidate.path("valid").asBoolean()).isTrue();
    }

    @Test
    void contentWithoutTableIsRejectedNotStoredDead()
            throws Exception {
        MvcResult result = saveRaw("armyDmnFvNoTable", "{}", "", 0);
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(result).path("message").asText())
                .contains("no decision table");
    }

    @Test
    void stringNumberIsCoercedBeforeMatching() throws Exception {
        String[][] rules = {{">= 100", "\"BIG\""},
                {">= 50", "\"MED\""}, {"< 50", "\"SMALL\""}};
        MvcResult saved = saveRaw("armyDmnFvStringNum",
                tableContent("FIRST", rules),
                tableXml("armyDmnFvStringNum", "FIRST", rules), 0);
        assertThat(saved.getResponse().getStatus()).isEqualTo(200);
        assertThat(evaluate("armyDmnFvStringNum",
                "{\"salary\":\"150\"}")
                .path("result").path("decision").asText())
                .isEqualTo("BIG");
        // "75" >= "100" lexicographically: coercion must win.
        assertThat(evaluate("armyDmnFvStringNum", "{\"salary\":\"75\"}")
                .path("result").path("decision").asText())
                .isEqualTo("MED");
        // The same values under UNIQUE overlap (>= 100 and >= 50 both
        // match 150): coercion makes the violation explicit instead
        // of a silent noResult.
        String[][] overlapping = {{">= 100", "\"BIG\""},
                {">= 50", "\"MED\""}};
        saveRaw("armyDmnFvStringUnique",
                tableContent("UNIQUE", overlapping),
                tableXml("armyDmnFvStringUnique", "UNIQUE", overlapping),
                0);
        JsonNode unique = evaluate("armyDmnFvStringUnique",
                "{\"salary\":\"150\"}");
        assertThat(unique.path("results").size()).isZero();
        assertThat(unique.path("warnings").toString())
                .contains("hitPolicyViolation:UNIQUE");
        JsonNode invalid = evaluate("armyDmnFvStringNum",
                "{\"salary\":\"abc\"}");
        assertThat(invalid.path("results").size()).isZero();
        assertThat(invalid.path("warnings").toString())
                .contains("invalidInput:salary");
    }

    @Test
    void escapeAndNullOutputsFailValidateAndBlockDeploy()
            throws Exception {
        String[][] escape = {{">= 1000", "\"a \\u2014 b\""},
                {"-", "\"MANUAL\""}};
        assertValidateInvalidAndDeployBlocked("armyDmnFvEscape", escape);
        String[][] nullOut = {{">= 1000", "null"},
                {"-", "\"MANUAL\""}};
        assertValidateInvalidAndDeployBlocked("armyDmnFvNullOut", nullOut);
    }

    private void assertValidateInvalidAndDeployBlocked(String key,
            String[][] rules) throws Exception {
        MvcResult saved = saveRaw(key, tableContent("FIRST", rules),
                tableXml(key, "FIRST", rules), 0);
        assertThat(saved.getResponse().getStatus()).isEqualTo(200);
        JsonNode validate = json(mvc.perform(as(post(
                        "/api/modeling/definitions/dmn/" + key
                                + "/validate"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(validate.path("valid").asBoolean()).isFalse();
        mvc.perform(as(post("/api/modeling/definitions/dmn/" + key
                        + "/deploy"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void adminPassesWorkGateAndForbiddenMessageIsHuman()
            throws Exception {
        String[][] rules = {{">= 1000", "\"APPROVE\""},
                {"-", "\"MANUAL\""}};
        saveRaw("armyDmnFvAdminTable", tableContent("FIRST", rules),
                tableXml("armyDmnFvAdminTable", "FIRST", rules), 0);
        mvc.perform(as(put("/api/platform-api/decision-service-models/"
                        + "armyDmnFvAdminSvc"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Svc\",\"outputDecisions\":"
                                + "[{\"decisionKey\":"
                                + "\"armyDmnFvAdminTable\"}]}"))
                .andExpect(status().isOk());
        // Admin alone (no access-forms) evaluates and reads history.
        JsonNode service = json(mvc.perform(as(post(
                        "/api/platform-api/decision-service-models/"
                                + "armyDmnFvAdminSvc/evaluate"),
                        tenant, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000}}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(service.path("outputs").path("decision").asText())
                .isEqualTo("APPROVE");
        mvc.perform(as(get("/api/work/decisions"), tenant, "admin"))
                .andExpect(status().isOk());
        // A caller with neither gets a human 403, no internal name.
        MvcResult forbidden = mvc.perform(as(post(
                        "/api/platform-api/decision-service-models/"
                                + "armyDmnFvAdminSvc/evaluate"),
                        tenant, "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000}}"))
                .andReturn();
        assertThat(forbidden.getResponse().getStatus()).isEqualTo(403);
        String body = forbidden.getResponse().getContentAsString();
        assertThat(body).doesNotContain("access-forms")
                .contains("do not have permission");
    }

    @Test
    void crossTenantEvaluateLeavesNoHistoryRow() throws Exception {
        String[][] rules = {{">= 1000", "\"APPROVE\""},
                {"-", "\"MANUAL\""}};
        saveRaw("armyDmnFvTenantA", tableContent("FIRST", rules),
                tableXml("armyDmnFvTenantA", "FIRST", rules), 0);
        String tenantB = tenant + "-b";
        int before = decisionHistoryCount(tenantB);
        mvc.perform(as(post("/api/modeling/definitions/dmn/"
                        + "armyDmnFvTenantA/evaluate"), tenantB, GROUPS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000}}"))
                .andExpect(status().isNotFound());
        mvc.perform(as(post("/api/modeling/definitions/dmn/"
                        + "armyDmnFvTenantA/evaluate"), tenantB, GROUPS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000}}"))
                .andExpect(status().isNotFound());
        assertThat(decisionHistoryCount(tenantB)).isEqualTo(before);
    }

    private int decisionHistoryCount(String tenantId) throws Exception {
        JsonNode history = json(mvc.perform(as(
                        get("/api/work/decisions"), tenantId, GROUPS))
                .andExpect(status().isOk()).andReturn());
        return history.path("items").size();
    }
}
