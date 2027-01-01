package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
 * HTTP-layer tests for the Modeling module: save/version, version history,
 * edit locks and save conflicts, tenant isolation, DMN/BPMN/CMMN validation
 * problems, real BPMN/CMMN deploy+start and DMN evaluate on the Flowable
 * engines, and the default-tenant seeds.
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
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(org.springframework.test.web.servlet.request
                        .MockMvcRequestBuilders.get("/")
                        .header("X-Groups", "access-modeling-write,access-design"))
                .build();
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
                        .header(GROUPS, "managers,access-modeling-write")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("dmn"))
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.tenantId").value("default"))
                .andExpect(jsonPath("$.content.hitPolicy").value("FIRST"))
                .andExpect(jsonPath("$.xml").value("<definitions/>"))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());

        // Overwriting requires expectedVersion (not opt-in protection).
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_VERSION_CONFLICT"));
        String bodyV2 = body.replace("\"xml\"",
                "\"expectedVersion\":1,\"xml\"");
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(bodyV2))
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

        // Another tenant does not see the custom definition. The
        // loanDecision seed is per-tenant (EXP-W5-5): the other
        // tenant gets its own pristine seed v1, never this tenant's.
        mockMvc.perform(get(BASE + "/dmn/" + key)
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_DEFINITION_NOT_FOUND"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        mockMvc.perform(get(BASE + "/dmn/loanDecision")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.tenantId").value(otherTenant));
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
        // Process-id mismatch is an error: deploy would register the
        // definition under the XML id and start by key would fail
        // (wave2 bpmn-qa-adversarial-2).
        for (JsonNode problem : problems) {
            if ("MODELING_XML_ID_MISMATCH".equals(problem.path("id").asString())) {
                assertThat(problem.path("severity").asString()).isEqualTo("error");
            }
        }
    }

    @Test
    void validateCompilableBpmnElementsAndDeployBlocksGraphXmlMismatch() throws Exception {
        String key = "modelingOnly" + System.nanoTime();
        String content = """
                {"nodes":[
                    {"id":"start","type":"multipleStart","label":"Start",
                     "props":{"eventDefinitions":"message:go; timer:PT1H"}},
                    {"id":"complex","type":"complexGateway","label":"Join","props":{}},
                    {"id":"choreo","type":"choreographyTask","label":"Choreo",
                     "props":{"participantName":"Bank"}},
                    {"id":"store","type":"dataStore","label":"Store","props":{}},
                    {"id":"end","type":"cancelEnd","label":"Cancel","props":{}}],
                 "edges":[{"id":"e1","source":"start","target":"complex"},
                          {"id":"e2","source":"complex","target":"end"}]}
                """;
        String validateBody = "{\"content\":" + content + "}";
        MvcResult result = mockMvc.perform(
                        post(BASE + "/bpmn/" + key + "/validate")
                                .header(USER, "olivia").header(TENANT, "default")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validateBody))
                .andExpect(status().isOk())
                // Multiple start / complex gateway / choreography
                // compile at deploy now: warnings only, no
                // modeling-only error. Content without XML is still
                // invalid overall (deploy runs the XML, §7.1).
                .andExpect(jsonPath("$.valid").value(false))
                .andReturn();
        JsonNode problems = objectMapper
                .readTree(result.getResponse().getContentAsString())
                .path("problems");
        assertThat(problemIds(problems)).contains(
                "BPMN_CHOREOGRAPHY_MESSAGE_MISSING",
                "BPMN_CANCEL_NOT_IN_TRANSACTION",
                "BPMN_DATA_NAME_MISSING",
                "MODELING_XML_MISSING")
                .doesNotContain("BPMN_MODELING_ONLY_NOT_DEPLOYABLE",
                        "BPMN_ENGINE_NOT_SUPPORTED");

        String saveBody = "{\"type\":\"bpmn\",\"key\":\"" + key
                + "\",\"name\":\"Modeling Only\",\"content\":" + content
                + ",\"xml\":\"<definitions><process id=\\\"" + key
                + "\\\"/></definitions>\"}";
        mockMvc.perform(post(BASE).header(USER, "olivia")
                        .header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(saveBody))
                .andExpect(status().isOk());
        // The saved XML does not contain the compilable graph
        // elements, so deploy blocks instead of silently dropping
        // them (real compiles are covered by
        // ModelingEngineLimitsTest).
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(
                        containsString("not present in the saved XML")));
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

    /**
     * Design seeds customerOnboarding/customerCase/riskDecision models; the
     * modeling editors must find matching definitions (previously 404 with
     * only the loan* seeds present), with XML from the classpath resources
     * and editor content that validates without errors against that XML
     * (the customer-case human task has no assignee in the resource XML,
     * which is a warning, not an error).
     */
    @Test
    void designSeededCustomerAndRiskDefinitionsExistAndValidateWithoutErrors()
            throws Exception {
        assertSeededDefinition("bpmn", "customerOnboarding", "Customer Onboarding",
                "customerOnboarding");
        assertSeededDefinition("cmmn", "customerCase", "Customer Case", "customerCase");
        assertSeededDefinition("dmn", "riskDecision", "Risk Decision", "riskDecision");

        // Content shape the editors open on (not an empty/default graph).
        mockMvc.perform(get(BASE + "/bpmn/customerOnboarding")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.nodes.length()").value(8))
                .andExpect(jsonPath("$.content.edges.length()").value(7))
                .andExpect(jsonPath("$.xml").value(containsString("${serviceRegistryTask}")));
        mockMvc.perform(get(BASE + "/cmmn/customerCase")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.nodes.length()").value(2))
                .andExpect(jsonPath("$.content.sentries.length()").value(1));
        mockMvc.perform(get(BASE + "/dmn/riskDecision")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.hitPolicy").value("FIRST"))
                .andExpect(jsonPath("$.content.inputs.length()").value(1))
                .andExpect(jsonPath("$.content.outputs.length()").value(1))
                .andExpect(jsonPath("$.content.rules.length()").value(2));
    }

    private void assertSeededDefinition(String type, String key, String name,
                                        String xmlMarker) throws Exception {
        MvcResult result = mockMvc.perform(get(BASE + "/" + type + "/" + key)
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value(type))
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.version").isNumber())
                .andExpect(jsonPath("$.xml").value(containsString(xmlMarker)))
                .andReturn();
        JsonNode definition = objectMapper.readTree(result.getResponse().getContentAsString());
        String validateBody = objectMapper.writeValueAsString(java.util.Map.of(
                "content", definition.path("content"),
                "xml", definition.path("xml").asString()));
        MvcResult validated = mockMvc.perform(post(BASE + "/" + type + "/" + key + "/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(validateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andReturn();
        JsonNode problems = objectMapper
                .readTree(validated.getResponse().getContentAsString()).path("problems");
        for (JsonNode problem : problems) {
            assertThat(problem.path("severity").asString())
                    .as("seed %s/%s problem %s", type, key, problem)
                    .isNotEqualTo("error");
        }
        // Versions endpoint must not 404 for a seeded definition either.
        mockMvc.perform(get(BASE + "/" + type + "/" + key + "/versions")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value(key));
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

    @Test
    void versionsListNewestFirstAndGetExactVersionWithTenantIsolation() throws Exception {
        String key = "versioned" + System.nanoTime();
        String otherTenant = "other" + System.nanoTime();
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "V1", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "V2", 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        // Full definitions (content + xml), newest first.
        mockMvc.perform(get(BASE + "/dmn/" + key + "/versions")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].version").value(2))
                .andExpect(jsonPath("$[0].name").value("V2"))
                .andExpect(jsonPath("$[0].content.marker").value("V2"))
                .andExpect(jsonPath("$[0].xml").value(containsString("V2")))
                .andExpect(jsonPath("$[1].version").value(1))
                .andExpect(jsonPath("$[1].name").value("V1"))
                .andExpect(jsonPath("$[1].content.marker").value("V1"))
                .andExpect(jsonPath("$[1].xml").value(containsString("V1")));

        mockMvc.perform(get(BASE + "/dmn/" + key + "/versions/1")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.name").value("V1"));

        // Missing version, missing definition, and another tenant all read as 404.
        mockMvc.perform(get(BASE + "/dmn/" + key + "/versions/99")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_DEFINITION_NOT_FOUND"));
        mockMvc.perform(get(BASE + "/dmn/noSuch" + System.nanoTime() + "/versions")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_DEFINITION_NOT_FOUND"));
        mockMvc.perform(get(BASE + "/dmn/" + key + "/versions")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(BASE + "/dmn/" + key + "/versions/1")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound());
    }

    @Test
    void lockAcquireConflictUnlockAndSaveBlockedForOtherOwner() throws Exception {
        String key = "locked" + System.nanoTime();
        String otherTenant = "other" + System.nanoTime();
        String lockPath = BASE + "/dmn/" + key + "/lock";
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "V1", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(get(lockPath).header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("dmn"))
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.locked").value(false));

        mockMvc.perform(post(lockPath).header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(true))
                .andExpect(jsonPath("$.owner").value("olivia"))
                .andExpect(jsonPath("$.acquiredAt").isNotEmpty())
                .andExpect(jsonPath("$.expiresAt").isNotEmpty());

        // Same owner re-acquiring refreshes instead of conflicting.
        mockMvc.perform(post(lockPath).header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(true))
                .andExpect(jsonPath("$.owner").value("olivia"));

        // Another owner conflicts, with the current owner named in the message.
        mockMvc.perform(post(lockPath).header(USER, "bob").header(TENANT, "default"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MODELING_LOCKED"))
                .andExpect(jsonPath("$.message").value(containsString("olivia")));
        mockMvc.perform(get(lockPath).header(USER, "bob").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(true))
                .andExpect(jsonPath("$.owner").value("olivia"));

        // Cross-tenant/ghost keys are 404 like GET/deploy, not orphan locks.
        mockMvc.perform(post(lockPath).header(USER, "bob").header(TENANT, otherTenant))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(lockPath).header(USER, "bob").header(TENANT, otherTenant))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(BASE + "/dmn/ghostNeverExisted/lock")
                        .header(USER, "bob").header(TENANT, "default"))
                .andExpect(status().isNotFound());

        // Save by a non-owner is blocked; the owner can still save.
        mockMvc.perform(post(BASE).header(USER, "bob").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "BobEdit", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MODELING_LOCKED"))
                .andExpect(jsonPath("$.message").value(containsString("olivia")));
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "V2", 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        // Only the owner may unlock; unlocking twice is idempotent.
        mockMvc.perform(delete(lockPath).header(USER, "bob").header(TENANT, "default"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MODELING_LOCKED"));
        mockMvc.perform(delete(lockPath).header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(false));
        mockMvc.perform(delete(lockPath).header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(false));
        mockMvc.perform(get(lockPath).header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(false));

        // After release another user can take the lock; no X-User means 'system'.
        mockMvc.perform(post(lockPath).header(USER, "bob").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("bob"));
        mockMvc.perform(delete(lockPath).header(USER, "bob").header(TENANT, "default"))
                .andExpect(status().isOk());
        String systemKey = "systemLock" + System.nanoTime();
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(systemKey, "V1", null)))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/dmn/" + systemKey + "/lock").header(USER, "system").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(true))
                .andExpect(jsonPath("$.owner").value("system"));
        mockMvc.perform(delete(BASE + "/dmn/" + systemKey + "/lock").header(USER, "system").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.locked").value(false));
    }

    @Test
    void expectedVersionConflictAndMatchingSavePasses() throws Exception {
        String key = "optimistic" + System.nanoTime();

        // No definition yet: latest is 0, so expectedVersion 0 creates version 1.
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "V1", 0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        // Stale expectation conflicts and names expected/actual.
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "Stale", 0)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MODELING_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.message").value(containsString("expected version 0")))
                .andExpect(jsonPath("$.message").value(containsString("actual latest version is 1")));

        // Matching expectation passes; omitting it over an existing
        // definition conflicts instead of overwriting silently.
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "V2", 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "V3", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.message")
                        .value(containsString("expectedVersion is required")));
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dmnSaveBody(key, "Future", 99)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MODELING_VERSION_CONFLICT"));
    }

    @Test
    void deployCompilesLinkEventPairForEngine() throws Exception {
        // Stored XML keeps standard link throw/catch; the OSS parser
        // rejects linkEventDefinition, so deploy compiles the pair away.
        String key = "linkProbe" + System.nanoTime();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Definitions_%s" targetNamespace="http://orchestrate.example/bpmn">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:startEvent id="start"/>
                    <bpmn:intermediateThrowEvent id="linkT">
                      <bpmn:linkEventDefinition id="linkT_def" name="toEnd"/>
                    </bpmn:intermediateThrowEvent>
                    <bpmn:intermediateCatchEvent id="linkC">
                      <bpmn:linkEventDefinition id="linkC_def" name="toEnd"/>
                    </bpmn:intermediateCatchEvent>
                    <bpmn:endEvent id="end"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="linkT"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="linkC" targetRef="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key, key);
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("type", "bpmn");
        body.put("key", key);
        body.put("name", "Link Probe");
        body.put("content", java.util.Map.of("nodes", java.util.List.of(), "edges", java.util.List.of()));
        body.put("xml", xml);
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(key));
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processDefinitionKey").value(key));
    }

    @Test
    void validateCmmnReportsParentSentryAndReferenceProblems() throws Exception {
        String body = """
                {"content":{"nodes":[
                    {"id":"stageA","type":"stage","label":"A","props":{"parentId":"stageB"}},
                    {"id":"stageB","type":"stage","label":"B","props":{"parentId":"stageA"}},
                    {"id":"task1","type":"humanTask","label":"Review","props":{"parentId":"task2"}},
                    {"id":"task2","type":"humanTask","label":"Check","props":{"assignee":"olivia"}},
                    {"id":"proc","type":"processTask","label":"Process","props":{"parentId":"stageA"}},
                    {"id":"caseT","type":"caseTask","label":"Case","props":{"parentId":"stageA"}},
                    {"id":"dec","type":"decisionTask","label":"Decide","props":{"parentId":"stageA"}},
                    {"id":"timer","type":"timerEvent","label":"Timer","props":{"parentId":"stageA"}},
                    {"id":"weird","type":"gateway","label":"Nope","props":{}}],
                   "edges":[{"id":"e1","source":"task1","target":"ghost"}],
                   "sentries":[
                    {"id":"s1","kind":"entry","targetId":"ghostTarget","sourceId":"task1",
                     "standardEvent":"occur"},
                    {"id":"s2","kind":"entry","targetId":"task1","sourceId":"ghostSource",
                     "standardEvent":"complete"},
                    {"id":"s3","kind":"exit","targetId":"task1","sourceId":"task2",
                     "standardEvent":"bogusEvent","condition":"${amount >"},
                    {"id":"s4","kind":"sideways","targetId":"task1"}]},
                 "xml":"<definitions><case id=\\"otherCase\\"/></definitions>"}
                """;
        MvcResult result = mockMvc.perform(post(BASE + "/cmmn/loanCase/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andReturn();
        JsonNode problems = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("problems");
        assertThat(problemIds(problems)).contains(
                "CMMN_PARENT_CYCLE",
                "CMMN_PARENT_NOT_STAGE",
                "CMMN_NODE_TYPE_UNKNOWN",
                "CMMN_EDGE_TARGET_UNKNOWN",
                "CMMN_SENTRY_TARGET_UNKNOWN",
                "CMMN_SENTRY_SOURCE_UNKNOWN",
                "CMMN_SENTRY_SOURCE_MISSING",
                "CMMN_SENTRY_KIND_INVALID",
                "CMMN_SENTRY_EXIT_TARGET_NOT_STAGE",
                "CMMN_SENTRY_EVENT_INVALID",
                "CMMN_SENTRY_CONDITION_INVALID",
                "CMMN_PROCESS_REFERENCE_MISSING",
                "CMMN_CASE_REFERENCE_MISSING",
                "CMMN_DECISION_REFERENCE_MISSING",
                "CMMN_TIMER_EXPRESSION_MISSING",
                "CMMN_HUMAN_TASK_ASSIGNEE_MISSING",
                "MODELING_XML_ID_MISMATCH");
        // A MISSING case reference (no key chosen yet) is a
        // draft warning (MRR-323 note); missing process
        // (IDREF37) and decision (MRR-323) references are
        // errors, as are structure and the case-id mismatch
        // (deploy/start would not find the case). A present
        // but ghost case key blocks instead (MRR-247).
        for (JsonNode problem : problems) {
            String id = problem.path("id").asString();
            if ("CMMN_CASE_REFERENCE_MISSING".equals(id)) {
                assertThat(problem.path("severity").asString()).isEqualTo("warning");
            }
            if ("CMMN_PROCESS_REFERENCE_MISSING".equals(id)
                    || "CMMN_DECISION_REFERENCE_MISSING".equals(id)) {
                assertThat(problem.path("severity").asString()).isEqualTo("error");
            }
            if ("MODELING_XML_ID_MISMATCH".equals(id)) {
                assertThat(problem.path("severity").asString()).isEqualTo("error");
            }
            if ("CMMN_PARENT_CYCLE".equals(id)) {
                assertThat(problem.path("severity").asString()).isEqualTo("error");
            }
        }
    }

    @Test
    void cmmnExtraElementsValidateDeployStartAndCaseFileCompiles() throws Exception {
        // New node types are whitelisted; missing config warns per type.
        // caseFileItem compiles at deploy to a case variable, so it no
        // longer warns as not supported.
        String validateBody = """
                {"content":{"nodes":[
                    {"id":"plain","type":"task","label":"Manual","props":{}},
                    {"id":"svc","type":"serviceTask","label":"Svc","props":{}},
                    {"id":"scr","type":"scriptTask","label":"Scr","props":{}},
                    {"id":"http","type":"httpTask","label":"Http","props":{}},
                    {"id":"sig","type":"signalEventListener","label":"Sig","props":{}},
                    {"id":"varL","type":"variableEventListener","label":"Var","props":{}},
                    {"id":"gen","type":"genericEventListener","label":"Gen","props":{}},
                    {"id":"doc","type":"caseFileItem","label":"Doc","props":{}}],
                   "edges":[],"sentries":[]}}
                """;
        MvcResult validated = mockMvc.perform(post(BASE + "/cmmn/extraCase/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(validateBody))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode problems = objectMapper
                .readTree(validated.getResponse().getContentAsString()).path("problems");
        assertThat(problemIds(problems)).contains(
                "CMMN_SERVICE_TASK_CONFIG_MISSING",
                "CMMN_SCRIPT_TASK_SCRIPT_MISSING",
                "CMMN_HTTP_TASK_URL_MISSING",
                "CMMN_SIGNAL_REFERENCE_MISSING",
                "CMMN_VARIABLE_LISTENER_NAME_MISSING",
                "CMMN_EVENT_LISTENER_EVENT_MISSING")
                .doesNotContain("CMMN_NODE_TYPE_UNKNOWN",
                        "CMMN_CASE_FILE_ITEM_NOT_SUPPORTED");

        // Engine-accepted XML for the new types deploys and starts; script
        // and http tasks sit behind a user-event sentry so they do not run.
        String key = "extraElementsCase" + System.nanoTime();
        String content = """
                {"nodes":[
                  {"id":"review","type":"humanTask","label":"Review",
                   "props":{"assignee":"olivia","blocking":false}},
                  {"id":"svc","type":"serviceTask","label":"Svc",
                   "props":{"expression":"${true}"}},
                  {"id":"sig","type":"signalEventListener","label":"Sig",
                   "props":{"signalRef":"extraSignal"}},
                  {"id":"varL","type":"variableEventListener","label":"Var",
                   "props":{"variableName":"approved","variableChangeType":"update"}},
                  {"id":"gen","type":"genericEventListener","label":"Gen",
                   "props":{"eventKey":"loanApproved","channelKey":"loanInternalInbound"}},
                  {"id":"gate","type":"userEventListener","label":"Gate","props":{}},
                  {"id":"scr","type":"scriptTask","label":"Scr",
                   "props":{"scriptFormat":"groovy","script":"1"}},
                  {"id":"http","type":"httpTask","label":"Http",
                   "props":{"httpMethod":"GET","httpUrl":"https://example.com"}}],
                 "edges":[
                   {"id":"sentry_gate","source":"gate","target":"scr","kind":"entry"},
                   {"id":"sentry_gate2","source":"gate","target":"http","kind":"entry"}],
                 "sentries":[]}
                """;
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Extra Elements">
                    <casePlanModel id="plan" name="Plan" autoComplete="true">
                      <planItem id="pi_review" definitionRef="review"/>
                      <planItem id="pi_svc" definitionRef="svc"/>
                      <planItem id="pi_sig" definitionRef="sig"/>
                      <planItem id="pi_varL" definitionRef="varL"/>
                      <planItem id="pi_gen" definitionRef="gen"/>
                      <planItem id="pi_gate" definitionRef="gate"/>
                      <planItem id="pi_scr" definitionRef="scr">
                        <entryCriterion id="ec_scr" sentryRef="sentry_gate"/>
                      </planItem>
                      <planItem id="pi_http" definitionRef="http">
                        <entryCriterion id="ec_http" sentryRef="sentry_gate2"/>
                      </planItem>
                      <sentry id="sentry_gate">
                        <planItemOnPart id="on_gate" sourceRef="pi_gate">
                          <standardEvent>occur</standardEvent>
                        </planItemOnPart>
                      </sentry>
                      <sentry id="sentry_gate2">
                        <planItemOnPart id="on_gate2" sourceRef="pi_gate">
                          <standardEvent>occur</standardEvent>
                        </planItemOnPart>
                      </sentry>
                      <humanTask id="review" name="Review" isBlocking="false"
                                 flowable:assignee="olivia"/>
                      <task id="svc" name="Svc" flowable:type="java"
                            flowable:expression="${true}"/>
                      <eventListener id="sig" name="Sig"
                                     flowable:signalRef="extraSignal"/>
                      <eventListener id="varL" name="Var"
                                     flowable:variableName="approved"
                                     flowable:variableChangeType="update"/>
                      <eventListener id="gen" name="Gen">
                        <extensionElements>
                          <flowable:eventType>loanApproved</flowable:eventType>
                          <flowable:channelKey>loanInternalInbound</flowable:channelKey>
                        </extensionElements>
                      </eventListener>
                      <userEventListener id="gate" name="Gate"/>
                      <task id="scr" name="Scr" flowable:type="script"
                            flowable:scriptFormat="groovy">
                        <extensionElements>
                          <flowable:script>1</flowable:script>
                        </extensionElements>
                      </task>
                      <task id="http" name="Http" flowable:type="http">
                        <extensionElements>
                          <flowable:field name="requestMethod" stringValue="GET"/>
                          <flowable:field name="requestUrl"
                                          stringValue="https://example.com"/>
                        </extensionElements>
                      </task>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key);
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("type", "cmmn");
        body.put("key", key);
        body.put("name", "Extra Elements");
        body.put("content", objectMapper.readTree(content));
        body.put("xml", xml);
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(key));
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty());

        // Case file items compile to a case variable + enforcer:
        // deploy and start succeed (deep coverage in
        // ModelingEngineLimitsTest).
        String docKey = "caseFileCase" + System.nanoTime();
        body.put("key", docKey);
        body.put("content", objectMapper.readTree(
                "{\"nodes\":[{\"id\":\"doc\",\"type\":\"caseFileItem\","
                        + "\"label\":\"Doc\",\"props\":{}}],"
                        + "\"edges\":[],\"sentries\":[]}"));
        body.put("xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Case File">
                    <caseFileModel id="caseFileModel">
                      <caseFileItem id="doc" name="Doc"/>
                    </caseFileModel>
                    <casePlanModel id="plan" name="Plan" autoComplete="true"/>
                  </case>
                </definitions>
                """.formatted(docKey));
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/cmmn/" + docKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/cmmn/" + docKey + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty());
    }

    @Test
    void seedCmmnExistsValidatesCleanDeploysAndStarts() throws Exception {
        String otherTenant = "other" + System.nanoTime();
        MvcResult seed = mockMvc.perform(get(BASE + "/cmmn/loanCase")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("cmmn"))
                .andExpect(jsonPath("$.name").value("Loan Case"))
                .andExpect(jsonPath("$.content.nodes.length()").value(8))
                .andExpect(jsonPath("$.content.sentries.length()").value(3))
                .andExpect(jsonPath("$.xml").value(containsString("planItemReviewLoan")))
                .andExpect(jsonPath("$.xml").value(containsString("form:reference")))
                .andExpect(jsonPath("$.xml").value(containsString("sla:reference")))
                .andExpect(jsonPath("$.xml").value(containsString("discretionaryItem")))
                .andExpect(jsonPath("$.xml").value(containsString("<timerExpression>PT4H")))
                .andReturn();
        JsonNode definition = objectMapper.readTree(seed.getResponse().getContentAsString());
        String validateBody = objectMapper.writeValueAsString(java.util.Map.of(
                "content", definition.path("content"),
                "xml", definition.path("xml").asString()));
        mockMvc.perform(post(BASE + "/cmmn/loanCase/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(validateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.problems.length()").value(0));

        mockMvc.perform(post(BASE + "/cmmn/loanCase/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentId").isNotEmpty())
                .andExpect(jsonPath("$.key").value("loanCase"))
                .andExpect(jsonPath("$.version").isNumber());
        mockMvc.perform(post(BASE + "/cmmn/loanCase/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"applicant\":\"Olivia\",\"amount\":50000}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty())
                .andExpect(jsonPath("$.caseDefinitionKey").value("loanCase"));

        // The seed materialises per tenant (EXP-W5-5): another
        // tenant reads its own pristine loanCase v1, and the
        // loanApplication form / loanApplicationSLA seeds it
        // references materialise per tenant too (residual fix), so
        // deploy/start there succeed like in the default tenant.
        mockMvc.perform(get(BASE + "/cmmn/loanCase")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.tenantId").value(otherTenant));
        mockMvc.perform(post(BASE + "/cmmn/loanCase/deploy")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("loanCase"));
        mockMvc.perform(post(BASE + "/cmmn/loanCase/start")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty())
                .andExpect(jsonPath("$.caseDefinitionKey").value("loanCase"));
    }

    @Test
    void saveDeployStartCmmnWithTenantIsolation() throws Exception {
        String key = "loanCheckCase" + System.nanoTime();
        String otherTenant = "other" + System.nanoTime();
        String body = cmmnSaveBody(key);

        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("cmmn"))
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.version").value(1));
        mockMvc.perform(get(BASE).param("type", "cmmn")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='" + key + "')].version").value(hasItem(1)));

        mockMvc.perform(post(BASE + "/cmmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentId").isNotEmpty())
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.version").isNumber());
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"applicant\":\"Olivia\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty())
                .andExpect(jsonPath("$.caseDefinitionKey").value(key));

        // Another tenant cannot read, deploy or start the default tenant's case.
        mockMvc.perform(get(BASE + "/cmmn/" + key)
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_DEFINITION_NOT_FOUND"));
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/deploy")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/start")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isNotFound());

        // The same key saved in the other tenant is its own
        // definition; its loanApplication/loanApplicationSLA
        // references are the per-tenant seeds (EXP-W5-5 residual
        // fix), so they resolve in that tenant too and deploy/start
        // succeed there — without ever touching the default
        // tenant's definition above.
        mockMvc.perform(post(BASE).header(USER, "other-tenant-user")
                        .header(TENANT, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(otherTenant));
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/deploy")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value(key));
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/start")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"applicant\":\"Other\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseInstanceId").isNotEmpty())
                .andExpect(jsonPath("$.caseDefinitionKey").value(key));
    }


    @Test
    void caseViewTriggerUserEventAndPlanDiscretionary() throws Exception {
        String otherTenant = "other" + System.nanoTime();
        MvcResult deployed = mockMvc.perform(post(BASE + "/cmmn/loanCase/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andReturn();
        assertThat(deployed.getResponse().getStatus())
                .withFailMessage("deploy loanCase: %s",
                        deployed.getResponse().getContentAsString())
                .isEqualTo(200);
        MvcResult started = mockMvc.perform(post(BASE + "/cmmn/loanCase/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"applicant\":\"Olivia\",\"amount\":50000}}"))
                .andExpect(status().isOk())
                .andReturn();
        String caseId = objectMapper
                .readTree(started.getResponse().getContentAsString())
                .path("caseInstanceId").asString();
        String viewPath = "/api/modeling/cases/" + caseId + "/view";
        String userEventsPath = "/api/modeling/cases/" + caseId + "/user-events";
        String discretionaryPath = "/api/modeling/cases/" + caseId + "/discretionary";

        MvcResult viewResult = mockMvc.perform(get(viewPath)
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caseInstanceId").value(caseId))
                .andExpect(jsonPath("$.caseDefinitionKey").value("loanCase"))
                .andExpect(jsonPath("$.variables.applicant").value("Olivia"))
                .andExpect(jsonPath("$.variables.amount").value(50000))
                .andReturn();
        JsonNode view = objectMapper
                .readTree(viewResult.getResponse().getContentAsString());
        // Plan items carry definition/name/type/state and the parent stage.
        assertThat(planItem(view, "reviewLoan").path("type").asString())
                .isEqualTo("humanTask");
        assertThat(planItem(view, "reviewLoan").path("name").asString())
                .isEqualTo("Review loan");
        assertThat(planItem(view, "reviewLoan").path("stageDefinitionId").asString())
                .isEqualTo("reviewStage");
        // Entry criterion not met yet: available, not active.
        assertThat(planItemState(view, "reviewLoan")).isEqualTo("available");
        assertThat(planItemState(view, "reviewStage")).isEqualTo("active");
        // Both user events are triggerable; the fragment is discretionary.
        assertThat(definitionIds(view.path("userEvents")))
                .contains("approveLoan", "cancelReview");
        assertThat(definitionIds(view.path("discretionaryItems")))
                .withFailMessage("view=%s", view)
                .containsExactly("additionalChecks");
        // Deploy compiles the planning table to a manual-activation plan
        // item, so a real instance waits (available/enabled) unplanned.
        JsonNode discretionary = view.path("discretionaryItems").get(0);
        assertThat(discretionary.path("discretionary").asBoolean()).isTrue();
        assertThat(discretionary.path("id").asString())
                .withFailMessage("view=%s", view).isNotBlank();
        assertThat(discretionary.path("state").asString())
                .isIn("available", "enabled");
        assertThat(discretionary.path("type").asString()).isEqualTo("planFragment");
        assertThat(discretionary.path("stageDefinitionId").asString())
                .isEqualTo("reviewStage");

        // Tenant isolation and unknown case both read as 404.
        mockMvc.perform(get(viewPath)
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_CASE_NOT_FOUND"));
        mockMvc.perform(get("/api/modeling/cases/noSuchCase/view")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_CASE_NOT_FOUND"));
        mockMvc.perform(post(userEventsPath)
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"approveLoan\"}"))
                .andExpect(status().isNotFound());

        // Unknown definition 404, non-user-event 409, missing id 400.
        mockMvc.perform(post(userEventsPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"ghostEvent\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_PLAN_ITEM_NOT_FOUND"));
        mockMvc.perform(post(userEventsPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"reviewLoan\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_PLAN_ITEM_NOT_TRIGGERABLE"));
        mockMvc.perform(post(userEventsPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_PLAN_ITEM_DEFINITION_REQUIRED"));

        // Plan the discretionary fragment: it and its human task go active.
        MvcResult planned = mockMvc.perform(post(discretionaryPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"additionalChecks\"}"))
                .andReturn();
        assertThat(planned.getResponse().getStatus())
                .withFailMessage("plan discretionary: %s",
                        planned.getResponse().getContentAsString())
                .isEqualTo(200);
        JsonNode plannedView = objectMapper
                .readTree(planned.getResponse().getContentAsString());
        assertThat(planItemState(plannedView, "additionalChecks")).isEqualTo("active");
        assertThat(planItemState(plannedView, "requestDocuments")).isEqualTo("active");
        assertThat(definitionIds(plannedView.path("discretionaryItems"))).isEmpty();

        // Planning again, planning a non-discretionary item, unknown item.
        mockMvc.perform(post(discretionaryPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"additionalChecks\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_PLAN_ITEM_NOT_AVAILABLE"));
        mockMvc.perform(post(discretionaryPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"reviewLoan\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_PLAN_ITEM_NOT_AVAILABLE"));
        mockMvc.perform(post(discretionaryPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"ghostItem\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("MODELING_PLAN_ITEM_NOT_FOUND"));

        // Trigger approve: the entry sentry releases the review human task.
        MvcResult triggered = mockMvc.perform(post(userEventsPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"approveLoan\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode triggeredView = objectMapper
                .readTree(triggered.getResponse().getContentAsString());
        assertThat(planItemState(triggeredView, "approveLoan")).isEqualTo("completed");
        assertThat(planItemState(triggeredView, "reviewLoan")).isEqualTo("active");
        assertThat(definitionIds(triggeredView.path("userEvents")))
                .containsExactly("cancelReview");

        // Triggering the same event again conflicts with its current state.
        mockMvc.perform(post(userEventsPath)
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"planItemDefinitionId\":\"approveLoan\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_PLAN_ITEM_NOT_AVAILABLE"))
                .andExpect(jsonPath("$.message").value(containsString("completed")));
    }

    @Test
    void validateCmmnReferenceExistenceCasePropsAndDataContract() throws Exception {
        String otherTenant = "other" + System.nanoTime();
        String body = """
                {"content":{"nodes":[
                    {"id":"stageA","type":"stage","label":"A","props":{
                        "completionCondition":"${done",
                        "securityPolicyKey":"bad key!",
                        "sequenceKey":"loanSequence",
                        "businessStatus":"In review",
                        "caseViewPageKey":"missingPage"}},
                    {"id":"proc","type":"processTask","label":"Process","props":{
                        "parentId":"stageA","processKey":"missingProcess"}},
                    {"id":"caseT","type":"caseTask","label":"Case","props":{
                        "parentId":"stageA","caseKey":"missingCase"}},
                    {"id":"dec","type":"decisionTask","label":"Decide","props":{
                        "parentId":"stageA","decisionKey":"missingDecision"}},
                    {"id":"task1","type":"humanTask","label":"Review","props":{
                        "parentId":"stageA","assignee":"olivia",
                        "formKey":"missingForm","slaKey":"missingSla",
                        "completionCondition":"${reviewed}",
                        "discretionaryParentId":"proc"}}],
                   "edges":[],"sentries":[],
                   "caseProps":{"securityPolicyKey":"loanPolicy",
                                "sequenceKey":"bad sequence!",
                                "businessStatus":"Open",
                                "caseViewPageKey":"loanCasePage",
                                "initiator":"initiator",
                                "candidateStarterGroups":"managers"},
                   "variables":[
                     {"name":"amount","type":"number","required":true},
                     {"name":"amount","type":"weird"},
                     {"name":"9bad","type":"string"}]},
                 "xml":""}
                """;
        MvcResult result = mockMvc.perform(post(BASE + "/cmmn/referenceCheck/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                // Reference gaps warn only, but the unclosed completion
                // condition ${done is a syntax error: not deployable.
                .andExpect(jsonPath("$.valid").value(false))
                .andReturn();
        JsonNode problems = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("problems");
        assertThat(problemIds(problems)).contains(
                "CMMN_PROCESS_REFERENCE_NOT_FOUND",
                "CMMN_CASE_REFERENCE_NOT_FOUND",
                "CMMN_DECISION_REFERENCE_NOT_FOUND",
                "CMMN_FORM_REFERENCE_NOT_FOUND",
                "CMMN_SLA_REFERENCE_NOT_FOUND",
                "CMMN_CASE_VIEW_PAGE_NOT_FOUND",
                "CMMN_REFERENCE_KEY_INVALID",
                "CMMN_COMPLETION_CONDITION_INVALID",
                "CMMN_COMPLETION_CONDITION_NOT_CONTAINER",
                "CMMN_DISCRETIONARY_PARENT_INVALID",
                "CMMN_DATA_CONTRACT_DUPLICATE",
                "CMMN_DATA_CONTRACT_TYPE_INVALID",
                "CMMN_DATA_CONTRACT_NAME_INVALID");
        for (JsonNode problem : problems) {
            // Form/SLA/process/decision gaps and missing XML
            // block deploy, so they are validate errors too
            // (§7.1, IDREF37, MRR-323). A present-but-ghost
            // case key blocks too (MRR-247); only a missing
            // case reference and case-view page gaps warn.
            String id = problem.path("id").asString();
            assertThat(problem.path("severity").asString()).isEqualTo(
                    id.equals("CMMN_SENTRY_CONDITION_INVALID")
                            || id.equals("CMMN_FORM_REFERENCE_NOT_FOUND")
                            || id.equals("CMMN_SLA_REFERENCE_NOT_FOUND")
                            || id.equals("CMMN_PROCESS_REFERENCE_NOT_FOUND")
                            || id.equals("CMMN_CASE_REFERENCE_NOT_FOUND")
                            || id.equals("CMMN_DECISION_REFERENCE_NOT_FOUND")
                            || id.equals("MODELING_XML_MISSING")
                            ? "error" : "warning");
        }

        // References that exist in the tenant produce no NOT_FOUND warnings;
        // the same graph in another tenant cannot see the default-only
        // seeds (process/page), while the loanCase/loanDecision pair
        // and the loanApplication form / loanApplicationSLA seeds
        // materialise per tenant (EXP-W5-5) and resolve there too.
        String existing = """
                {"content":{"nodes":[
                    {"id":"stageA","type":"stage","label":"A","props":{
                        "completionCondition":"${done}",
                        "caseViewPageKey":"loanCasePage"}},
                    {"id":"proc","type":"processTask","label":"Process","props":{
                        "parentId":"stageA","processKey":"loanApproval"}},
                    {"id":"caseT","type":"caseTask","label":"Case","props":{
                        "parentId":"stageA","caseKey":"loanCase"}},
                    {"id":"dec","type":"decisionTask","label":"Decide","props":{
                        "parentId":"stageA","decisionKey":"loanDecision"}},
                    {"id":"task1","type":"humanTask","label":"Review","props":{
                        "parentId":"stageA","assignee":"olivia",
                        "formKey":"loanApplication","slaKey":"loanApplicationSLA"}}],
                   "edges":[],"sentries":[],
                   "variables":[{"name":"amount","type":"number","required":true}]},
                 "xml":"<definitions><case id=\\"referenceCheck\\"/></definitions>"}
                """;
        MvcResult ok = mockMvc.perform(post(BASE + "/cmmn/referenceCheck/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(existing))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(problemIds(objectMapper
                .readTree(ok.getResponse().getContentAsString()).path("problems")))
                .noneMatch(id -> id.endsWith("_NOT_FOUND"));

        MvcResult foreign = mockMvc.perform(post(BASE + "/cmmn/referenceCheck/validate")
                        .header(USER, "other-tenant-user").header(TENANT, otherTenant)
                        .contentType(MediaType.APPLICATION_JSON).content(existing))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(problemIds(objectMapper
                .readTree(foreign.getResponse().getContentAsString()).path("problems")))
                .contains("CMMN_PROCESS_REFERENCE_NOT_FOUND",
                        "CMMN_CASE_VIEW_PAGE_NOT_FOUND")
                .doesNotContain("CMMN_CASE_REFERENCE_NOT_FOUND",
                        "CMMN_DECISION_REFERENCE_NOT_FOUND",
                        "CMMN_FORM_REFERENCE_NOT_FOUND",
                        "CMMN_SLA_REFERENCE_NOT_FOUND");
    }

    @Test
    void completionConditionExitSentryDeploysAndExitsStage() throws Exception {
        // XML shaped like the editor generates for completionCondition: an
        // if-part-only exit sentry <stageId>_completionSentry plus an
        // exitCriterion on the stage plan item.
        String key = "completionCase" + System.nanoTime();
        String content = """
                {"nodes":[
                  {"id":"stageA","type":"stage","label":"A","props":{
                      "completionCondition":"${reviewed}"}},
                  {"id":"taskA","type":"humanTask","label":"Task A","props":{
                      "parentId":"stageA","assignee":"olivia"}},
                  {"id":"stageB","type":"stage","label":"B","props":{}},
                  {"id":"taskB","type":"humanTask","label":"Task B","props":{
                      "parentId":"stageB","assignee":"olivia"}}],
                 "edges":[],"sentries":[]}
                """;
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             xmlns:flowable="http://flowable.org/cmmn"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Completion Case">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="pi_stageA" definitionRef="stageA">
                        <exitCriterion id="stageA_completionSentry_criterion"
                                       sentryRef="stageA_completionSentry"/>
                      </planItem>
                      <planItem id="pi_stageB" definitionRef="stageB"/>
                      <sentry id="stageA_completionSentry" name="completion">
                        <ifPart><condition xsi:type="tExpression">${reviewed}</condition></ifPart>
                      </sentry>
                      <stage id="stageA" name="A">
                        <planItem id="pi_taskA" definitionRef="taskA"/>
                        <humanTask id="taskA" name="Task A" flowable:assignee="olivia"/>
                      </stage>
                      <stage id="stageB" name="B">
                        <planItem id="pi_taskB" definitionRef="taskB"/>
                        <humanTask id="taskB" name="Task B" flowable:assignee="olivia"/>
                      </stage>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key);

        // Validator recognises the generated sentry; without it, it warns.
        String validateBody = objectMapper.writeValueAsString(java.util.Map.of(
                "content", objectMapper.readTree(content), "xml", xml));
        MvcResult validated = mockMvc.perform(post(BASE + "/cmmn/" + key + "/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(validateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andReturn();
        assertThat(problemIds(objectMapper
                .readTree(validated.getResponse().getContentAsString()).path("problems")))
                .doesNotContain("CMMN_COMPLETION_SENTRY_MISSING",
                        "CMMN_COMPLETION_CONDITION_INVALID");
        String noSentryBody = objectMapper.writeValueAsString(java.util.Map.of(
                "content", objectMapper.readTree(content),
                "xml", "<definitions><case id=\"" + key + "\"/></definitions>"));
        MvcResult noSentry = mockMvc.perform(post(BASE + "/cmmn/" + key + "/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON).content(noSentryBody))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(problemIds(objectMapper
                .readTree(noSentry.getResponse().getContentAsString()).path("problems")))
                .contains("CMMN_COMPLETION_SENTRY_MISSING");

        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("type", "cmmn");
        body.put("key", key);
        body.put("name", "Completion Case");
        body.put("content", objectMapper.readTree(content));
        body.put("xml", xml);
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk());
        MvcResult started = mockMvc.perform(post(BASE + "/cmmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"reviewed\":true}}"))
                .andExpect(status().isOk())
                .andReturn();
        String caseId = objectMapper
                .readTree(started.getResponse().getContentAsString())
                .path("caseInstanceId").asString();
        MvcResult viewResult = mockMvc.perform(
                        get("/api/modeling/cases/" + caseId + "/view")
                                .header(USER, "olivia").header(TENANT, "default"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode view = objectMapper
                .readTree(viewResult.getResponse().getContentAsString());
        // The completion exit sentry fired for stage A; stage B keeps the
        // case alive with its human task active.
        assertThat(planItemState(view, "stageA")).isIn("terminated", "completed");
        assertThat(planItemState(view, "stageB")).isEqualTo("active");
        assertThat(planItemState(view, "taskB")).isEqualTo("active");
    }

    private String cmmnSaveBody(String key) throws Exception {
        String content = """
                {"nodes":[
                  {"id":"reviewStage","type":"stage","label":"Review","props":{}},
                  {"id":"reviewLoan","type":"humanTask","label":"Review loan",
                   "props":{"parentId":"reviewStage","assignee":"olivia",
                            "formKey":"loanApplication","slaKey":"loanApplicationSLA"}}],
                 "edges":[],"sentries":[]}
                """;
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:form="http://example.com/form"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Loan Check Case">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="planItemReviewStage" definitionRef="reviewStage"/>
                      <stage id="reviewStage" name="Review">
                        <planItem id="planItemReviewLoan" definitionRef="reviewLoan"/>
                        <humanTask id="reviewLoan" name="Review loan"
                                   flowable:assignee="olivia"
                                   flowable:formKey="loanApplication">
                          <extensionElements>
                            <form:reference key="loanApplication"/>
                            <sla:reference key="loanApplicationSLA"/>
                          </extensionElements>
                        </humanTask>
                      </stage>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key);
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("type", "cmmn");
        body.put("key", key);
        body.put("name", "Loan Check Case");
        body.put("content", objectMapper.readTree(content));
        body.put("xml", xml);
        return objectMapper.writeValueAsString(body);
    }

    private String dmnSaveBody(String key, String name, Integer expectedVersion)
            throws Exception {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("type", "dmn");
        body.put("key", key);
        body.put("name", name);
        body.put("content", java.util.Map.of("hitPolicy", "FIRST", "marker", name));
        body.put("xml", "<definitions data-name=\"" + name + "\"/>");
        if (expectedVersion != null) {
            body.put("expectedVersion", expectedVersion);
        }
        return objectMapper.writeValueAsString(body);
    }


    private JsonNode planItem(JsonNode view, String definitionId) {
        for (JsonNode item : view.path("planItems")) {
            if (definitionId.equals(item.path("definitionId").asString())) {
                return item;
            }
        }
        throw new AssertionError("No plan item '" + definitionId + "' in " + view);
    }

    private String planItemState(JsonNode view, String definitionId) {
        return planItem(view, definitionId).path("state").asString();
    }

    private java.util.List<String> definitionIds(JsonNode items) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        items.forEach(item -> ids.add(item.path("definitionId").asString()));
        return ids;
    }

    private java.util.List<String> problemIds(JsonNode problems) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        problems.forEach(p -> ids.add(p.path("id").asString()));
        return ids;
    }

    @Test
    void saveViaModelingApiRegistersInDesignRegistry() throws Exception {
        // cmmn-regression-adversarial-1: model lưu qua modeling API không
        // được mồ côi — Design registry (Ctrl+K/Recent) phải thấy.
        String key = "armyOrphan" + System.nanoTime();
        String body = """
                {"type":"cmmn","key":"%s","name":"Army Orphan Case",
                 "content":{"nodes":[],"edges":[]},"xml":"<definitions/>"}
                """.formatted(key);
        mockMvc.perform(post(BASE).header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-modeling-write,access-design")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        // SEC-3 designer seed: access-modeling-write holds
        // VIEW+EDIT on the default app, so olivia lists the
        // registry entry; a caller with no design group cannot.
        String asOlivia = mockMvc.perform(
                        get("/api/design/models?type=cmmn&q=" + key)
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS,
                                "access-modeling-write,access-design"))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        org.assertj.core.api.Assertions.assertThat(asOlivia)
                .contains(key);
        String asStranger = mockMvc.perform(
                        get("/api/design/models?type=cmmn&q=" + key)
                        .header(USER, "mallory").header(TENANT, "default")
                        .header(GROUPS, "users"))
                .andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(asStranger)
                .doesNotContain(key);
        mockMvc.perform(get("/api/design/models?type=cmmn&q=" + key)
                        .header(USER, "root").header(TENANT, "default")
                        .header(GROUPS,
                                "access-modeling-write,access-design,admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value(key))
                .andExpect(jsonPath("$[0].name").value("Army Orphan Case"));
    }
}
