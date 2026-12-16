package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HTTP-layer tests for the Modeling module: save/version, tenant isolation,
 * DMN/BPMN validation problems, real BPMN deploy+start and DMN evaluate on
 * the Flowable engines, and the default-tenant seeds.
 */
@SpringBootTest
class ModelingHttpTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String BASE = "/api/modeling/definitions";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void saveIncrementsVersionAndTenantIsolationHidesDefinition() throws Exception {
        String key = "loanCheck" + System.nanoTime();
        String otherTenant = "other" + System.nanoTime();
        String body = """
                {"type":"dmn","key":"%s","name":"Loan Check",
                 "content":{"hitPolicy":"FIRST",
                   "inputs":[{"id":"in1","label":"Salary","expression":"salary","typeRef":"number"}],
                   "outputs":[{"id":"out1","label":"Approved","name":"approved","typeRef":"boolean"}],
                   "rules":[{"id":"r1","inputEntries":[">= 1000"],"outputEntries":["true"]}]},
                 "xml":"<definitions/>"}
                """.formatted(key);

        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "managers")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("dmn"))
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.tenantId").value("default"))
                .andExpect(jsonPath("$.content.hitPolicy").value("FIRST"))
                .andExpect(jsonPath("$.xml").value("<definitions/>"))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());

        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        mockMvc.perform(get(BASE + "/dmn/" + key).header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        // Latest-per-key list, filtered by type.
        mockMvc.perform(get(BASE).param("type", "dmn")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='" + key + "')].version").value(hasItem(2)));

        // Another tenant sees neither the definition nor the seed.
        mockMvc.perform(get(BASE + "/dmn/" + key)
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_DEFINITION_NOT_FOUND"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        mockMvc.perform(get(BASE + "/dmn/loanDecision")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound());
    }

    @Test
    void validateDmnReportsBadHitPolicyAndRuleColumnMismatch() throws Exception {
        String body = """
                {"content":{"hitPolicy":"SOMETIMES",
                   "inputs":[{"id":"in1","label":"Salary","expression":"salary","typeRef":"number"},
                             {"id":"in2","label":"Tier","expression":"","typeRef":"string"}],
                   "outputs":[{"id":"out1","label":"Approved","name":"not a name","typeRef":"boolean"}],
                   "rules":[{"id":"r1","inputEntries":[">= 1000"],"outputEntries":["true","extra"]}]},
                 "xml":"<definitions><decision id=\\"otherKey\\"/></definitions>"}
                """;
        MvcResult result = mockMvc.perform(post(BASE + "/dmn/loanCheck/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andReturn();
        JsonNode problems = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("problems");
        assertThat(problemIds(problems)).contains(
                "DMN_HIT_POLICY_INVALID",
                "DMN_RULE_INPUT_ENTRIES_MISMATCH",
                "DMN_RULE_OUTPUT_ENTRIES_MISMATCH",
                "DMN_INPUT_EXPRESSION_EMPTY",
                "DMN_OUTPUT_NAME_INVALID",
                "MODELING_XML_ID_MISMATCH");
    }

    @Test
    void validateBpmnReportsMissingStartAndBrokenEdges() throws Exception {
        String body = """
                {"content":{"nodes":[
                    {"id":"task1","type":"userTask","label":"Review"},
                    {"id":"task1","type":"userTask","label":"Duplicate"},
                    {"id":"timer1","type":"boundaryEvent","label":"Timer"},
                    {"id":"end1","type":"endEvent","label":"End"}],
                   "edges":[{"id":"e1","source":"task1","target":"ghost"}]},
                 "xml":"<definitions><process id=\\"otherProcess\\"/></definitions>"}
                """;
        MvcResult result = mockMvc.perform(post(BASE + "/bpmn/loanApproval/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andReturn();
        JsonNode problems = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("problems");
        assertThat(problemIds(problems)).contains(
                "BPMN_START_MISSING",
                "BPMN_NODE_ID_DUPLICATE",
                "BPMN_EDGE_TARGET_UNKNOWN",
                "BPMN_BOUNDARY_ATTACHED_TO_MISSING",
                "MODELING_XML_ID_MISMATCH");
        // Process-id mismatch is a warning, not an error.
        for (JsonNode problem : problems) {
            if ("MODELING_XML_ID_MISMATCH".equals(problem.path("id").asString())) {
                assertThat(problem.path("severity").asString()).isEqualTo("warning");
            }
        }
    }

    @Test
    void seedsExistAndValidateClean() throws Exception {
        mockMvc.perform(get(BASE + "/dmn/loanDecision")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Loan Decision"))
                .andExpect(jsonPath("$.content.hitPolicy").value("FIRST"))
                .andExpect(jsonPath("$.content.inputs.length()").value(2))
                .andExpect(jsonPath("$.content.outputs.length()").value(2))
                .andExpect(jsonPath("$.content.rules.length()").value(2))
                .andExpect(jsonPath("$.xml").value(org.hamcrest.Matchers.containsString("loanDecision")));

        MvcResult bpmn = mockMvc.perform(get(BASE + "/bpmn/loanApproval")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Loan Approval"))
                .andExpect(jsonPath("$.xml").value(
                        org.hamcrest.Matchers.containsString("${serviceRegistryTask}")))
                .andReturn();
        JsonNode definition = objectMapper.readTree(bpmn.getResponse().getContentAsString());
        String validateBody = objectMapper.writeValueAsString(java.util.Map.of(
                "content", definition.path("content"),
                "xml", definition.path("xml").asString()));
        mockMvc.perform(post(BASE + "/bpmn/loanApproval/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(validateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.problems.length()").value(0));
    }

    @Test
    void deployAndStartSeedBpmnOnRealEngine() throws Exception {
        mockMvc.perform(post(BASE + "/bpmn/loanApproval/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentId").isNotEmpty())
                .andExpect(jsonPath("$.key").value("loanApproval"))
                .andExpect(jsonPath("$.version").isNumber());

        mockMvc.perform(post(BASE + "/bpmn/loanApproval/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"customerId\":\"C-1\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processInstanceId").isNotEmpty())
                .andExpect(jsonPath("$.processDefinitionKey").value("loanApproval"));
    }

    @Test
    void evaluateSeedDmnDiffersBySalaryAndRiskTier() throws Exception {
        mockMvc.perform(post(BASE + "/dmn/loanDecision/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentId").isNotEmpty())
                .andExpect(jsonPath("$.key").value("loanDecision"))
                .andExpect(jsonPath("$.version").isNumber());

        mockMvc.perform(post(BASE + "/dmn/loanDecision/evaluate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000,\"riskTier\":\"LOW\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.result.approved").value(true))
                .andExpect(jsonPath("$.result.decision").value("APPROVE"));

        mockMvc.perform(post(BASE + "/dmn/loanDecision/evaluate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":500,\"riskTier\":\"LOW\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.approved").value(false))
                .andExpect(jsonPath("$.result.decision").value("MANUAL_REVIEW"));

        // High salary but HIGH risk tier also falls through to manual review.
        mockMvc.perform(post(BASE + "/dmn/loanDecision/evaluate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":5000,\"riskTier\":\"HIGH\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.decision").value("MANUAL_REVIEW"));
    }

    @Test
    void deployAndStartExtendedBpmnSubprocessPoolMessageScriptDmnCall() throws Exception {
        // DMN + called process phải deploy trước để businessRule/call chạy được.
        mockMvc.perform(post(BASE + "/dmn/loanDecision/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/bpmn/loanApproval/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk());

        String key = "loanExtended" + System.nanoTime();
        String content = """
                {"nodes":[
                  {"id":"poolBank","type":"pool","label":"Bank","x":40,"y":40,"w":900,"h":360,"props":{}},
                  {"id":"laneOps","type":"lane","label":"Ops","x":68,"y":60,"w":850,"h":300,"props":{"parentId":"poolBank"}},
                  {"id":"start","type":"startEvent","label":"Start","x":110,"y":110,"props":{"parentId":"laneOps"}},
                  {"id":"sub","type":"subProcess","label":"Review","x":200,"y":80,"w":360,"h":220,"props":{"parentId":"laneOps","expanded":true}},
                  {"id":"subStart","type":"startEvent","label":"Sub start","x":230,"y":160,"props":{"parentId":"sub"}},
                  {"id":"review","type":"userTask","label":"Review","x":320,"y":140,"props":{"parentId":"sub","assignee":"olivia"}},
                  {"id":"subEnd","type":"endEvent","label":"Sub end","x":500,"y":160,"props":{"parentId":"sub"}},
                  {"id":"script","type":"scriptTask","label":"Calc","x":620,"y":100,"props":{"parentId":"laneOps","scriptFormat":"groovy","script":"execution.setVariable('calculated', true)"}},
                  {"id":"dmn","type":"dmnTask","label":"Decide","x":620,"y":220,"props":{"decisionKey":"loanDecision","resultVariable":"decision"}},
                  {"id":"call","type":"callActivity","label":"Call","x":780,"y":220,"props":{"calledElement":"loanApproval"}},
                  {"id":"catchMsg","type":"intermediateMessage","label":"Wait docs","x":800,"y":100,"props":{"messageName":"docsReceived"}},
                  {"id":"end","type":"endEvent","label":"Done","x":880,"y":110,"props":{"parentId":"laneOps"}}],
                 "edges":[
                  {"id":"f1","source":"start","target":"sub"},
                  {"id":"f2","source":"subStart","target":"review"},
                  {"id":"f3","source":"review","target":"subEnd"},
                  {"id":"f4","source":"sub","target":"script"},
                  {"id":"f5","source":"script","target":"dmn"},
                  {"id":"f6","source":"dmn","target":"call"},
                  {"id":"f7","source":"call","target":"catchMsg"},
                  {"id":"f8","source":"catchMsg","target":"end"}]}
                """;
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
                    xmlns:dc="http://www.omg.org/spec/DD/20100524/DC"
                    id="Definitions_%s" targetNamespace="http://orchestrate.example/bpmn">
                  <collaboration id="Collaboration_1">
                    <participant id="poolBank" name="Bank" processRef="%s"/>
                  </collaboration>
                  <message id="Message_docsReceived" name="docsReceived"/>
                  <process id="%s" name="Loan Extended" isExecutable="true">
                    <laneSet id="LaneSet_1">
                      <lane id="laneOps" name="Ops">
                        <flowNodeRef>start</flowNodeRef><flowNodeRef>sub</flowNodeRef>
                        <flowNodeRef>script</flowNodeRef><flowNodeRef>end</flowNodeRef>
                      </lane>
                    </laneSet>
                    <startEvent id="start" name="Start"/>
                    <subProcess id="sub" name="Review">
                      <startEvent id="subStart" name="Sub start"/>
                      <userTask id="review" name="Review" flowable:assignee="olivia"/>
                      <endEvent id="subEnd" name="Sub end"/>
                      <sequenceFlow id="f2" sourceRef="subStart" targetRef="review"/>
                      <sequenceFlow id="f3" sourceRef="review" targetRef="subEnd"/>
                    </subProcess>
                    <scriptTask id="script" name="Calc" scriptFormat="groovy">
                      <script>execution.setVariable('calculated', true)</script>
                    </scriptTask>
                    <serviceTask id="dmn" name="Decide" flowable:type="dmn">
                      <extensionElements>
                        <flowable:field name="decisionTableReferenceKey">
                          <flowable:string>loanDecision</flowable:string>
                        </flowable:field>
                        <flowable:field name="decisionTableSameDeployment">
                          <flowable:string>false</flowable:string>
                        </flowable:field>
                      </extensionElements>
                    </serviceTask>
                    <callActivity id="call" name="Call" calledElement="loanApproval"/>
                    <intermediateCatchEvent id="catchMsg" name="Wait docs">
                      <messageEventDefinition id="catchMsg_messageDef" messageRef="Message_docsReceived"/>
                    </intermediateCatchEvent>
                    <endEvent id="end" name="Done"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="sub"/>
                    <sequenceFlow id="f4" sourceRef="sub" targetRef="script"/>
                    <sequenceFlow id="f5" sourceRef="script" targetRef="dmn"/>
                    <sequenceFlow id="f6" sourceRef="dmn" targetRef="call"/>
                    <sequenceFlow id="f7" sourceRef="call" targetRef="catchMsg"/>
                    <sequenceFlow id="f8" sourceRef="catchMsg" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key, key, key);
        String body = objectMapper.writeValueAsString(java.util.Map.of(
                "type", "bpmn", "key", key, "name", "Loan Extended",
                "content", objectMapper.readTree(content), "xml", xml));
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        String validateBody = objectMapper.writeValueAsString(java.util.Map.of(
                "content", objectMapper.readTree(content), "xml", xml));
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(validateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.problems.length()").value(0));

        mockMvc.perform(post(BASE + "/bpmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(key));
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":6000,\"riskTier\":\"LOW\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processInstanceId").isNotEmpty())
                .andExpect(jsonPath("$.processDefinitionKey").value(key));
    }

    @Test
    void validateExtendedBpmnReportsSubprocessAndReferenceProblems() throws Exception {
        String body = """
                {"content":{"nodes":[
                    {"id":"start","type":"startEvent","label":"Start","props":{}},
                    {"id":"sub","type":"subProcess","label":"Empty sub","props":{}},
                    {"id":"dmn","type":"dmnTask","label":"Decide","props":{}},
                    {"id":"call","type":"callActivity","label":"Call","props":{}},
                    {"id":"end","type":"endEvent","label":"End","props":{}}],
                   "edges":[{"id":"e1","source":"start","target":"sub"}]},
                 "xml":""}
                """;
        MvcResult result = mockMvc.perform(post(BASE + "/bpmn/extendedCheck/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode problems = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("problems");
        assertThat(problemIds(problems)).contains(
                "BPMN_SUBPROCESS_START_MISSING",
                "BPMN_SUBPROCESS_END_MISSING",
                "BPMN_DMN_DECISION_MISSING",
                "BPMN_CALL_ELEMENT_MISSING");
    }

    private java.util.List<String> problemIds(JsonNode problems) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        problems.forEach(p -> ids.add(p.path("id").asString()));
        return ids;
    }
}
