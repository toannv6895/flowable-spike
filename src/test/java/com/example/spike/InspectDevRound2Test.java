package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Inspect dev round-2 regressions (wave1 retest vote): a test run
 * of an undeployed case deploys the model under test itself
 * [docs: temporary deployment], and a model that needs start
 * variables says which ones instead of a generic 409.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class InspectDevRound2Test {

    private static final String INSPECTOR = "access-inspect,approvers";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write,admin";

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "inspect-dev2-" + System.nanoTime();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", groups);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder b)
            throws Exception {
        MvcResult r = mvc.perform(b).andReturn();
        assertThat(r.getResponse().getStatus())
                .as(r.getResponse().getContentAsString()).isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    private void saveDefinition(String type, String key, String content,
                                String xml) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree(content));
        body.put("xml", xml);
        ok(as(post("/api/modeling/definitions"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    @Test
    void undeployedCaseTestRunDeploysAndStarts() throws Exception {
        // Saved in Design, never deployed: the retest 409.
        // Matching editor content: an empty graph over full XML is
        // a validation error and deploy is blocked.
        saveDefinition("cmmn", ModelingSeedDefinitions.CMMN_KEY,
                ModelingSeedDefinitions.CMMN_CONTENT,
                ModelingSeedDefinitions.CMMN_XML);
        JsonNode detail = ok(as(post("/api/inspect/test-runs"), INSPECTOR)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"case\",\"definitionKey\":\""
                        + ModelingSeedDefinitions.CMMN_KEY
                        + "\",\"variables\":{}}"));
        assertThat(detail.path("type").asText()).isEqualTo("case");
        assertThat(detail.path("id").asText()).isNotBlank();
        assertThat(detail.path("isTestRun").asBoolean()).isTrue();
    }

    @Test
    void requiredVariablesAreListedAndNamedWhenMissing()
            throws Exception {
        // Required start variable declared in editor content.
        saveDefinition("bpmn", "armyNeedsInput",
                "{\"variables\":[{\"name\":\"customerId\","
                        + "\"type\":\"string\",\"required\":true}],"
                        + ModelingSeedDefinitions.BPMN_CONTENT.substring(
                                ModelingSeedDefinitions.BPMN_CONTENT
                                        .indexOf("\"nodes\"")),
                ModelingSeedDefinitions.BPMN_XML.replace(
                        "loanApproval", "armyNeedsInput"));
        JsonNode definitions = ok(as(get("/api/inspect/definitions"),
                INSPECTOR));
        JsonNode row = null;
        for (JsonNode item : definitions.path("items")) {
            if ("armyNeedsInput".equals(item.path("key").asText())) {
                row = item;
            }
        }
        assertThat(row).isNotNull();
        assertThat(row.path("requiredVariables").toString())
                .contains("customerId");

        // Missing: 422 naming the variable, not a generic 409.
        MvcResult missing = mvc.perform(as(post("/api/inspect/test-runs"),
                INSPECTOR).contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"process\",\"definitionKey\":"
                        + "\"armyNeedsInput\",\"variables\":{}}"))
                .andReturn();
        assertThat(missing.getResponse().getStatus()).isEqualTo(422);
        assertThat(missing.getResponse().getContentAsString())
                .contains("customerId")
                .doesNotContain("could not be started");

        // Provided: starts.
        JsonNode detail = ok(as(post("/api/inspect/test-runs"), INSPECTOR)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"process\",\"definitionKey\":"
                        + "\"armyNeedsInput\",\"variables\":"
                        + "{\"customerId\":\"C-1\"}}"));
        assertThat(detail.path("id").asText()).isNotBlank();
    }

    @Test
    void inputMappingVariablesAreRequiredButOutputsAreNot()
            throws Exception {
        String xml = ModelingSeedDefinitions.BPMN_XML
                .replace("loanApproval", "armyMapped")
                .replace("</process>",
                        "<serviceTask id=\"lookup\">"
                        + "<extensionElements>"
                        + "<sr:inputMapping>[{\"name\":\"customerId\","
                        + "\"variable\":\"customerId\"}]"
                        + "</sr:inputMapping>"
                        + "<sr:outputMapping>[{\"path\":\"name\","
                        + "\"variable\":\"customerName\"}]"
                        + "</sr:outputMapping>"
                        + "</extensionElements></serviceTask></process>");
        saveDefinition("bpmn", "armyMapped", "{}", xml);
        JsonNode definitions = ok(as(get("/api/inspect/definitions"),
                INSPECTOR));
        for (JsonNode item : definitions.path("items")) {
            if ("armyMapped".equals(item.path("key").asText())) {
                assertThat(item.path("requiredVariables").toString())
                        .contains("customerId")
                        .doesNotContain("customerName");
                return;
            }
        }
        throw new AssertionError("armyMapped not listed");
    }
}
