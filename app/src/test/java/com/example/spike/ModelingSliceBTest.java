package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.engineshared.application.JdkModelingHttpTransport;
import com.example.spike.engineshared.application.ModelingHttpTransport;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.ManagementService;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Slice B backend modeling: CMMN completion-neutral + case-role runtime
 * enforcement, real HTTP task (fake transport) + generic event listener
 * end-to-end through the channel runtime, and the stateless simulation
 * step API (sandbox script, Service Registry operation, DMN evaluate,
 * boundary/timer on the simulated clock).
 */
@SpringBootTest
class ModelingSliceBTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String WRITE = "access-modeling-write";
    private static final String BASE = "/api/modeling/definitions";

    static final AtomicReference<String> LAST_HTTP = new AtomicReference<>();

    @TestConfiguration
    static class FakeHttpConfig {
        @Bean
        @Primary
        ModelingHttpTransport fakeModelingHttpTransport() {
            return (method, url, headers, body) -> {
                LAST_HTTP.set(method + " " + url + " " + body);
                if (url.contains("/fail")) {
                    return new ModelingHttpTransport.Response(422,
                            "{\"reason\":\"nope\"}");
                }
                return new ModelingHttpTransport.Response(200,
                        "{\"ok\":true,\"score\":7}");
            };
        }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private CmmnHistoryService cmmnHistoryService;
    @Autowired private EventRuntimeService eventRuntimeService;
    @Autowired private ManagementService managementService;
    @Autowired private ServiceDefinitionService serviceRegistry;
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

    // --- 1. completion-neutral + case roles ---

    @Test
    void completionNeutralItemDoesNotBlockStageCompletion() throws Exception {
        String key = "neutralCase" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"stage1","type":"stage","label":"Stage","props":{"autoComplete":true}},
                  {"id":"main","type":"humanTask","label":"Main","props":{"parentId":"stage1","assignee":"olivia"}},
                  {"id":"optionalTask","type":"humanTask","label":"Optional","props":{"parentId":"stage1","assignee":"olivia","completionNeutralRule":"${optional}"}}],
                 "edges":[],"caseProps":{}}
                """, neutralXml(key));

        // optional=true: completing main completes the stage (and case)
        // although the neutral task never ran.
        String neutralCase = startCmmn(key, "{\"variables\":{\"optional\":true}}");
        completeCaseTask(neutralCase, "main");
        // Stage and case both auto-complete, so the case leaves the
        // runtime; history proves the neutral item was terminated by
        // the exit sentry instead of blocking.
        var historic = cmmnHistoryService
                .createHistoricPlanItemInstanceQuery()
                .planItemInstanceCaseInstanceId(neutralCase).list();
        assertThat(historic.stream()
                .filter(item -> "stage1".equals(
                        item.getPlanItemDefinitionId()))
                .findFirst().orElseThrow().getState())
                .isEqualTo("completed");
        assertThat(historic.stream()
                .filter(item -> "optionalTask".equals(
                        item.getPlanItemDefinitionId()))
                .findFirst().orElseThrow().getState())
                .isIn("terminated", "completed");
        assertThat(cmmnHistoryService.createHistoricCaseInstanceQuery()
                .caseInstanceId(neutralCase).singleResult().getState())
                .isEqualTo("completed");

        // optional=false: the same item is required and blocks the stage.
        String blockingCase = startCmmn(key,
                "{\"variables\":{\"optional\":false}}");
        completeCaseTask(blockingCase, "main");
        JsonNode blockingView = caseView(blockingCase);
        assertThat(planItemState(blockingView, "stage1")).isEqualTo("active");
        assertThat(planItemState(blockingView, "optionalTask"))
                .isEqualTo("active");
    }

    private String neutralXml(String key) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Neutral">
                    <cmmn:casePlanModel id="plan" name="Neutral" autoComplete="true">
                      <cmmn:planItem id="pi_stage1" definitionRef="stage1"/>
                      <cmmn:stage id="stage1" name="Stage" autoComplete="true">
                        <cmmn:planItem id="pi_main" definitionRef="main"/>
                        <cmmn:planItem id="pi_optionalTask" definitionRef="optionalTask">
                          <cmmn:itemControl>
                            <cmmn:completionNeutralRule>
                              <cmmn:condition>${optional}</cmmn:condition>
                            </cmmn:completionNeutralRule>
                          </cmmn:itemControl>
                        </cmmn:planItem>
                        <cmmn:humanTask id="main" name="Main" flowable:assignee="olivia"/>
                        <cmmn:humanTask id="optionalTask" name="Optional" flowable:assignee="olivia"/>
                      </cmmn:stage>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key);
    }

    @Test
    void caseRolesEnforceTriggerAndPlanByGroups() throws Exception {
        String key = "roleCase" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"main","type":"humanTask","label":"Main","props":{"assignee":"olivia"}},
                  {"id":"approve","type":"userEventListener","label":"Approve","props":{"authorizedRoleRefs":"reviewer"}},
                  {"id":"extra","type":"humanTask","label":"Extra","props":{"assignee":"olivia","discretionary":true,"performerRef":"approver"}}],
                 "edges":[],
                 "caseProps":{"caseRoles":"reviewer:loan-reviewers; approver:managers"}}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Roles">
                    <cmmn:caseRoles>
                      <cmmn:role id="role_reviewer" name="reviewer"/>
                      <cmmn:role id="role_approver" name="approver"/>
                    </cmmn:caseRoles>
                    <cmmn:casePlanModel id="plan" name="Roles" autoComplete="true">
                      <cmmn:planItem id="pi_main" definitionRef="main"/>
                      <cmmn:planItem id="pi_approve" definitionRef="approve"/>
                      <cmmn:planningTable id="plan_planningTable">
                        <cmmn:discretionaryItem id="di_extra" definitionRef="extra"/>
                      </cmmn:planningTable>
                      <cmmn:humanTask id="main" name="Main" flowable:assignee="olivia"/>
                      <cmmn:userEventListener id="approve" name="Approve"/>
                      <cmmn:humanTask id="extra" name="Extra" flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key));
        String caseId = startCmmn(key, "{}");

        // Planning needs the approver role's group (managers).
        caseAction(caseId, "discretionary", "extra", WRITE)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_CASE_ROLE_FORBIDDEN"));
        caseAction(caseId, "discretionary", "extra",
                WRITE + ",loan-reviewers")
                .andExpect(status().isForbidden());
        caseAction(caseId, "discretionary", "extra", WRITE + ",managers")
                .andExpect(status().isOk());

        // Triggering needs the reviewer role's group (loan-reviewers).
        caseAction(caseId, "user-events", "approve", WRITE + ",managers")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("MODELING_CASE_ROLE_FORBIDDEN"));
        caseAction(caseId, "user-events", "approve",
                WRITE + ",loan-reviewers")
                .andExpect(status().isOk());
    }

    // --- 2. HTTP task + generic event listener ---

    @Test
    void httpTaskExecutesThroughTransportAndSetsVariables() throws Exception {
        String key = "httpCase" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"call","type":"httpTask","label":"Call","props":{"httpMethod":"POST","httpUrl":"https://api.example.test/echo/${loanId}","httpBody":"{\\"loanId\\":\\"${loanId}\\"}"}},
                  {"id":"review","type":"humanTask","label":"Review","props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"call","target":"review","standardEvent":"complete"}],
                 "caseProps":{}}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Http">
                    <cmmn:casePlanModel id="plan" name="Http" autoComplete="true">
                      <cmmn:planItem id="pi_call" definitionRef="call"/>
                      <cmmn:planItem id="pi_review" definitionRef="review">
                        <cmmn:entryCriterion id="entryReview" sentryRef="sentryCall"/>
                      </cmmn:planItem>
                      <cmmn:sentry id="sentryCall">
                        <cmmn:planItemOnPart id="onCall" sourceRef="pi_call">
                          <cmmn:standardEvent>complete</cmmn:standardEvent>
                        </cmmn:planItemOnPart>
                      </cmmn:sentry>
                      <cmmn:task id="call" name="Call" flowable:type="http">
                        <cmmn:extensionElements>
                          <flowable:field name="requestMethod" stringValue="POST"/>
                          <flowable:field name="requestUrl" expression="https://api.example.test/echo/${loanId}"/>
                          <flowable:field name="requestBody" expression="{&quot;loanId&quot;:&quot;${loanId}&quot;}"/>
                        </cmmn:extensionElements>
                      </cmmn:task>
                      <cmmn:humanTask id="review" name="Review" flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key));
        String caseId = startCmmn(key,
                "{\"variables\":{\"loanId\":\"L-42\"}}");
        assertThat(LAST_HTTP.get())
                .isEqualTo("POST https://api.example.test/echo/L-42 "
                        + "{\"loanId\":\"L-42\"}");
        JsonNode view = caseView(caseId);
        assertThat(planItemState(view, "call")).isEqualTo("completed");
        assertThat(planItemState(view, "review")).isEqualTo("active");
        assertThat(view.path("variables").path("httpStatus").asInt())
                .isEqualTo(200);
        assertThat(view.path("variables").path("httpResponseBody")
                .path("score").asInt()).isEqualTo(7);
    }

    @Test
    void httpTransportSsrfGuard() {
        JdkModelingHttpTransport open =
                new JdkModelingHttpTransport("", 5, 1024);
        assertThatThrownBy(() -> open.guard("http://127.0.0.1/admin"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("non-public");
        assertThatThrownBy(() -> open.guard("file:///etc/passwd"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("scheme");
        assertThatThrownBy(() -> open.guard("https://user:pw@example.com/"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("user-info");
        JdkModelingHttpTransport allowlisted = new JdkModelingHttpTransport(
                "api.example.test,*.internal.example", 5, 1024);
        assertThatThrownBy(() -> allowlisted.guard("https://evil.test/"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("allowlist");
    }

    @Test
    void genericEventListenerActivatesPlanItemOnInternalPublish()
            throws Exception {
        String key = "eventCase" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"listener","type":"genericEventListener","label":"Approved","props":{"eventKey":"loanApproved","channelKey":"loanInternalInbound","correlation":"loanId=${loanId}","mappingOut":"approvedBy=approvedBy"}},
                  {"id":"review","type":"humanTask","label":"Review","props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"listener","target":"review","standardEvent":"occur"}],
                 "caseProps":{}}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Event">
                    <cmmn:casePlanModel id="plan" name="Event" autoComplete="true">
                      <cmmn:planItem id="pi_listener" definitionRef="listener"/>
                      <cmmn:planItem id="pi_review" definitionRef="review">
                        <cmmn:entryCriterion id="entryReview" sentryRef="sentryListener"/>
                      </cmmn:planItem>
                      <cmmn:sentry id="sentryListener">
                        <cmmn:planItemOnPart id="onListener" sourceRef="pi_listener">
                          <cmmn:standardEvent>occur</cmmn:standardEvent>
                        </cmmn:planItemOnPart>
                      </cmmn:sentry>
                      <cmmn:eventListener id="listener" name="Approved">
                        <cmmn:extensionElements>
                          <flowable:eventType>loanApproved</flowable:eventType>
                          <flowable:channelKey>loanInternalInbound</flowable:channelKey>
                          <flowable:eventCorrelationParameter name="loanId" type="string" value="${loanId}"/>
                          <flowable:eventOutParameter source="approvedBy" sourceType="string" target="approvedBy"/>
                        </cmmn:extensionElements>
                      </cmmn:eventListener>
                      <cmmn:humanTask id="review" name="Review" flowable:assignee="olivia"/>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key));
        // Deploy registers/checks the channel side: no warnings for the
        // seeded event+channel.
        MvcResult deploy = mockMvc.perform(post(BASE + "/cmmn/" + key
                        + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk()).andReturn();
        assertThat(read(deploy).path("warnings").size()).isZero();

        String loanId = "L-" + UUID.randomUUID();
        String caseId = startCmmn(key,
                "{\"variables\":{\"loanId\":\"" + loanId + "\"}}");
        assertThat(planItemState(caseView(caseId), "review"))
                .isNotEqualTo("active");

        eventRuntimeService.publishInbound("default", "loanInternalInbound",
                null, Map.of("loanId", loanId, "approvedBy", "olivia",
                        "amount", 10.0), null, "test");
        runAsyncJobs();
        JsonNode view = caseView(caseId);
        assertThat(planItemState(view, "listener")).isEqualTo("completed");
        assertThat(planItemState(view, "review")).isEqualTo("active");
        assertThat(view.path("variables").path("approvedBy").asText())
                .isEqualTo("olivia");
    }

    @Test
    void genericEventListenerMissingChannelWarnsAtDeploy() throws Exception {
        String key = "eventMissing" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"listener","type":"genericEventListener","label":"X","props":{"eventKey":"noSuchEvent","channelKey":"noSuchChannel"}}],
                 "edges":[],"caseProps":{}}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Missing">
                    <cmmn:casePlanModel id="plan" name="Missing" autoComplete="true">
                      <cmmn:planItem id="pi_listener" definitionRef="listener"/>
                      <cmmn:eventListener id="listener" name="X">
                        <cmmn:extensionElements>
                          <flowable:eventType>noSuchEvent</flowable:eventType>
                          <flowable:channelKey>noSuchChannel</flowable:channelKey>
                        </cmmn:extensionElements>
                      </cmmn:eventListener>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(key));
        MvcResult deploy = mockMvc.perform(post(BASE + "/cmmn/" + key
                        + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk()).andReturn();
        String warnings = read(deploy).path("warnings").toString();
        assertThat(warnings).contains("noSuchEvent").contains("noSuchChannel");
    }

    // --- 3. simulation step API ---

    @Test
    void simulationBpmnRunsScriptServiceDmnAndTimerBoundary()
            throws Exception {
        String serviceKey = "simCalc" + System.nanoTime();
        serviceRegistry.deploy(new ServiceDefinition(serviceKey, "calc",
                "SCRIPT", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("vat", new ServiceDefinition.OperationDefinition(
                        "vat", "execute", null, null, Map.of(), null,
                        List.of(new ServiceDefinition.ParameterDef("amount",
                                "double", true, null)),
                        List.of(), List.of(),
                        "{'total': #amount * 1.21}", null, null))));
        String key = "simProcess" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"script","type":"scriptTask","label":"Calc","props":{"scriptFormat":"spel","script":"total = amount * 2; execution.setVariable('label', upper('ok'))"}},
                  {"id":"svc","type":"serviceTask","label":"Vat","props":{"serviceKey":"%s","operationKey":"vat","mappingOut":"total=vatTotal"}},
                  {"id":"dmn","type":"dmnTask","label":"Decide","props":{"decisionKey":"loanDecision"}},
                  {"id":"gw","type":"exclusiveGateway","label":"Approved?","props":{}},
                  {"id":"review","type":"userTask","label":"Review","props":{}},
                  {"id":"timer","type":"boundaryTimer","label":"Overdue","props":{"hostId":"review","timerDuration":"PT60S"}},
                  {"id":"end","type":"endEvent","label":"Done","props":{}},
                  {"id":"escalated","type":"endEvent","label":"Escalated","props":{}}],
                 "edges":[
                  {"id":"f1","source":"start","target":"script"},
                  {"id":"f2","source":"script","target":"svc"},
                  {"id":"f3","source":"svc","target":"dmn"},
                  {"id":"f4","source":"dmn","target":"gw"},
                  {"id":"f5","source":"gw","target":"review","condition":"${approved}"},
                  {"id":"f6","source":"gw","target":"end"},
                  {"id":"f7","source":"review","target":"end"},
                  {"id":"f8","source":"timer","target":"escalated"}]}
                """.formatted(serviceKey), """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="Sim" isExecutable="true">
                    <startEvent id="start" name="Start"/>
                    <scriptTask id="script" name="Calc" scriptFormat="spel">
                      <script>total = amount * 2; execution.setVariable('label', upper('ok'))</script>
                    </scriptTask>
                    <serviceTask id="svc" name="Vat">
                      <extensionElements>
                        <sr:reference serviceKey="%s" operationKey="vat"/>
                      </extensionElements>
                    </serviceTask>
                    <businessRuleTask id="dmn" name="Decide"
                        flowable:decisionTableReferenceKey="loanDecision"/>
                    <exclusiveGateway id="gw" name="Approved?"/>
                    <userTask id="review" name="Review"/>
                    <boundaryEvent id="timer" name="Overdue" attachedToRef="review"
                        cancelActivity="true">
                      <timerEventDefinition>
                        <timeDuration>PT60S</timeDuration>
                      </timerEventDefinition>
                    </boundaryEvent>
                    <endEvent id="end" name="Done"/>
                    <endEvent id="escalated" name="Escalated"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="script"/>
                    <sequenceFlow id="f2" sourceRef="script" targetRef="svc"/>
                    <sequenceFlow id="f3" sourceRef="svc" targetRef="dmn"/>
                    <sequenceFlow id="f4" sourceRef="dmn" targetRef="gw"/>
                    <sequenceFlow id="f5" sourceRef="gw" targetRef="review">
                      <conditionExpression>${approved}</conditionExpression>
                    </sequenceFlow>
                    <sequenceFlow id="f6" sourceRef="gw" targetRef="end"/>
                    <sequenceFlow id="f7" sourceRef="review" targetRef="end"/>
                    <sequenceFlow id="f8" sourceRef="timer" targetRef="escalated"/>
                  </process>
                </definitions>
                """.formatted(key, serviceKey));

        JsonNode state = simStep("bpmn", key, Map.of(
                "variables", Map.of("amount", 100, "salary", 2000,
                        "riskTier", "LOW")));
        assertThat(texts(state.path("tokens"))).containsExactly("start");
        state = simStep("bpmn", key, echo(state, "step"));
        assertThat(texts(state.path("tokens"))).containsExactly("script");
        state = simStep("bpmn", key, echo(state, "step"));
        assertThat(state.path("variables").path("total").asLong())
                .isEqualTo(200);
        assertThat(state.path("variables").path("label").asText())
                .isEqualTo("OK");
        assertThat(texts(state.path("tokens"))).containsExactly("svc");
        state = simStep("bpmn", key, echo(state, "step"));
        assertThat(state.path("variables").path("vatTotal").asDouble())
                .isEqualTo(121.0);
        state = simStep("bpmn", key, echo(state, "step"));
        assertThat(state.path("variables").path("approved").asBoolean())
                .isTrue();
        assertThat(state.path("variables").path("decision").asText())
                .isEqualTo("APPROVE");
        state = simStep("bpmn", key, echo(state, "step"));
        assertThat(texts(state.path("tokens"))).containsExactly("review");
        assertThat(texts(state.path("awaiting"))).containsExactly("review");
        assertThat(state.path("timers").get(0).path("nodeId").asText())
                .isEqualTo("timer");
        assertThat(state.path("timers").get(0).path("dueInSeconds").asLong())
                .isEqualTo(60);
        // Simulated clock passes the boundary timer: review is
        // interrupted and the token takes the escalation path.
        Map<String, Object> advance = echo(state, "advanceTime");
        @SuppressWarnings("unchecked")
        Map<String, Object> action = (Map<String, Object>) advance
                .get("action");
        action.put("advanceSeconds", 61);
        state = simStep("bpmn", key, advance);
        assertThat(texts(state.path("tokens")))
                .containsExactly("escalated");
        assertThat(state.path("elapsedSeconds").asLong()).isEqualTo(61);
        state = simStep("bpmn", key, echo(state, "step"));
        assertThat(state.path("done").asBoolean()).isTrue();
    }

    @Test
    void simulationCmmnPlanTriggerTimerAndStageCompletion() throws Exception {
        String key = "simCase" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"stage1","type":"stage","label":"Stage","props":{"autoComplete":true}},
                  {"id":"main","type":"humanTask","label":"Main","props":{"parentId":"stage1"}},
                  {"id":"extra","type":"scriptTask","label":"Extra","props":{"parentId":"stage1","discretionary":true,"script":"bonus = 5"}},
                  {"id":"listener","type":"userEventListener","label":"Go","props":{"parentId":"stage1"}},
                  {"id":"after","type":"humanTask","label":"After","props":{"parentId":"stage1"}},
                  {"id":"timer","type":"timerEvent","label":"Wait","props":{"parentId":"stage1","timerDuration":"PT30S"}},
                  {"id":"timed","type":"humanTask","label":"Timed","props":{"parentId":"stage1"}}],
                 "edges":[
                  {"id":"e1","kind":"entry","source":"listener","target":"after","standardEvent":"occur"},
                  {"id":"e2","kind":"entry","source":"timer","target":"timed","standardEvent":"occur"}],
                 "caseProps":{}}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Sim">
                    <casePlanModel id="plan" name="Plan" autoComplete="true">
                      <planItem id="pi_stage1" definitionRef="stage1"/>
                      <stage id="stage1" name="Stage">
                        <planItem id="pi_main" definitionRef="main"/>
                        <planItem id="pi_listener" definitionRef="listener"/>
                        <planItem id="pi_after" definitionRef="after">
                          <entryCriterion id="e1_criterion" sentryRef="e1"/>
                        </planItem>
                        <planItem id="pi_timer" definitionRef="timer"/>
                        <planItem id="pi_timed" definitionRef="timed">
                          <entryCriterion id="e2_criterion" sentryRef="e2"/>
                        </planItem>
                        <sentry id="e1">
                          <planItemOnPart id="e1_onPart" sourceRef="pi_listener">
                            <standardEvent>occur</standardEvent>
                          </planItemOnPart>
                        </sentry>
                        <sentry id="e2">
                          <planItemOnPart id="e2_onPart" sourceRef="pi_timer">
                            <standardEvent>occur</standardEvent>
                          </planItemOnPart>
                        </sentry>
                        <planningTable id="stage1_planningTable">
                          <discretionaryItem id="di_extra" definitionRef="extra"/>
                        </planningTable>
                        <humanTask id="main" name="Main"/>
                        <task id="extra" name="Extra" flowable:type="script"
                              flowable:scriptFormat="groovy">
                          <extensionElements>
                            <flowable:script>bonus = 5</flowable:script>
                          </extensionElements>
                        </task>
                        <userEventListener id="listener" name="Go"/>
                        <humanTask id="after" name="After"/>
                        <timerEventListener id="timer" name="Wait">
                          <timerExpression><![CDATA[PT30S]]></timerExpression>
                        </timerEventListener>
                        <humanTask id="timed" name="Timed"/>
                      </stage>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key));
        JsonNode state = simStep("cmmn", key, Map.of());
        assertThat(state.path("status").path("stage1").asText())
                .isEqualTo("active");
        assertThat(state.path("status").path("main").asText())
                .isEqualTo("active");
        assertThat(state.path("status").path("extra").asText())
                .isEqualTo("available");
        // CMMN runtime parity: parent active but entry sentry not
        // fired reads "available" (not manually startable -- the
        // trigger guard below proves it), like a real plan item.
        assertThat(state.path("status").path("after").asText())
                .isEqualTo("available");
        JsonNode blocked = simStep("cmmn", key,
                echo(state, "trigger", "after"));
        assertThat(blocked.path("status").path("after").asText())
                .isEqualTo("available");

        state = simStep("cmmn", key, echo(state, "trigger", "extra"));
        assertThat(state.path("status").path("extra").asText())
                .isEqualTo("active");
        state = simStep("cmmn", key, echo(state, "step"));
        assertThat(state.path("status").path("extra").asText())
                .isEqualTo("completed");
        assertThat(state.path("variables").path("bonus").asLong())
                .isEqualTo(5);

        state = simStep("cmmn", key, echo(state, "trigger", "listener"));
        assertThat(state.path("status").path("after").asText())
                .isEqualTo("active");

        Map<String, Object> advance = echo(state, "advanceTime");
        @SuppressWarnings("unchecked")
        Map<String, Object> action = (Map<String, Object>) advance
                .get("action");
        action.put("advanceSeconds", 31);
        state = simStep("cmmn", key, advance);
        assertThat(state.path("status").path("timer").asText())
                .isEqualTo("completed");
        assertThat(state.path("status").path("timed").asText())
                .isEqualTo("active");

        state = simStep("cmmn", key, echo(state, "complete", "main"));
        state = simStep("cmmn", key, echo(state, "complete", "after"));
        state = simStep("cmmn", key, echo(state, "complete", "timed"));
        assertThat(state.path("status").path("stage1").asText())
                .isEqualTo("completed");
        assertThat(state.path("done").asBoolean()).isTrue();
    }

    @Test
    void simulationScriptSandboxRejectsJavaAccess() throws Exception {
        String key = "simSandbox" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"evil","type":"scriptTask","label":"Evil","props":{"scriptFormat":"groovy","script":"System.exit(0)"}},
                  {"id":"end","type":"endEvent","label":"Done","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"evil"},
                          {"id":"f2","source":"evil","target":"end"}]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    id="Defs" targetNamespace="http://example">
                  <process id="%s" name="Sandbox" isExecutable="true">
                    <startEvent id="start" name="Start"/>
                    <scriptTask id="evil" name="Evil" scriptFormat="groovy">
                      <script>System.exit(0)</script>
                    </scriptTask>
                    <endEvent id="end" name="Done"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="evil"/>
                    <sequenceFlow id="f2" sourceRef="evil" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key));
        JsonNode state = simStep("bpmn", key, Map.of());
        state = simStep("bpmn", key, echo(state, "step"));
        state = simStep("bpmn", key, echo(state, "step"));
        assertThat(state.path("warnings").toString())
                .contains("outside the sandbox");
        assertThat(texts(state.path("tokens"))).containsExactly("end");
    }

    // --- helpers ---

    private void saveModeling(String type, String key, String content,
                              String xml) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", objectMapper.readTree(content));
        body.put("xml", xml);
        mockMvc.perform(post(BASE).header(USER, "olivia")
                        .header(TENANT, "default").header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    private String startCmmn(String key, String body) throws Exception {
        // Start never deploys implicitly (wave1 runtime-1): deploy first.
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk());
        MvcResult result = mockMvc.perform(post(BASE + "/cmmn/" + key
                        + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        return read(result).path("caseInstanceId").asText();
    }

    private JsonNode caseView(String caseId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/modeling/cases/"
                        + caseId + "/view")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk()).andReturn();
        return read(result);
    }

    private org.springframework.test.web.servlet.ResultActions caseAction(
            String caseId, String action, String definitionId,
            String groups) throws Exception {
        return mockMvc.perform(post("/api/modeling/cases/" + caseId + "/"
                        + action)
                .header(USER, "olivia").header(TENANT, "default")
                .header(GROUPS, groups)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planItemDefinitionId\":\"" + definitionId
                        + "\"}"));
    }

    private void completeCaseTask(String caseId, String definitionId) {
        var tasks = cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseId).taskDefinitionKey(definitionId)
                .list();
        assertThat(tasks).hasSize(1);
        cmmnTaskService.complete(tasks.get(0).getId());
    }

    private String planItemState(JsonNode view, String definitionId) {
        for (JsonNode item : view.path("planItems")) {
            if (definitionId.equals(item.path("definitionId").asText())) {
                return item.path("state").asText();
            }
        }
        throw new AssertionError("No plan item " + definitionId + " in "
                + view.path("planItems"));
    }

    private JsonNode simStep(String type, String key,
                             Map<String, Object> body) throws Exception {
        MvcResult result = mockMvc.perform(post(BASE + "/" + type + "/"
                        + key + "/simulation/step")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn();
        return read(result);
    }

    /** Echoes a simulation response back as the next request state. */
    private Map<String, Object> echo(JsonNode state, String actionKind) {
        return echo(state, actionKind, null);
    }

    private Map<String, Object> echo(JsonNode state, String actionKind,
                                     String nodeId) {
        Map<String, Object> body = new LinkedHashMap<>();
        for (String field : List.of("tokens", "status", "visitedNodes",
                "visitedEdges", "joinArrivals", "tokenSince", "statusSince",
                "variables", "elapsedSeconds", "stepCount")) {
            body.put(field, objectMapper.convertValue(state.path(field),
                    Object.class));
        }
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("kind", actionKind);
        if (nodeId != null) {
            action.put("nodeId", nodeId);
        }
        body.put("action", action);
        return body;
    }

    private List<String> texts(JsonNode array) {
        List<String> result = new ArrayList<>();
        array.forEach(node -> result.add(node.asText()));
        return result;
    }

    private void runAsyncJobs() {
        for (int round = 0; round < 10; round++) {
            List<Job> jobs = managementService.createJobQuery().list();
            if (jobs.isEmpty()) {
                return;
            }
            jobs.forEach(job -> managementService.executeJob(job.getId()));
        }
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString());
    }
}
