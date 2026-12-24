package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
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
 * Engine-limit compiles (multiple event, complex gateway,
 * choreography, case file) deploy + start for real on the OSS
 * engines, unsafe shapes block with a clear 422, conversation
 * compiles as a grouping overlay on an executable model (pure
 * conversation diagrams block), and simulation process/call/case
 * tasks start the
 * child model for real instead of passing through.
 */
@SpringBootTest
class ModelingEngineLimitsTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String WRITE = "access-modeling-write";
    private static final String BASE = "/api/modeling/definitions";

    @Autowired private WebApplicationContext context;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private HistoryService historyService;
    @Autowired private ManagementService managementService;
    @Autowired private RepositoryService repositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private CmmnHistoryService cmmnHistoryService;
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

    // --- multiple event ---

    @Test
    void multipleCatchOrMessageAndTimerBothProceed() throws Exception {
        String key = "multiCatch" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"wait","type":"multipleCatch","label":"Wait",
                   "props":{"eventDefinitions":"message:goMsg; timer:PT1H"}},
                  {"id":"review","type":"userTask","label":"Review","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"wait"},
                          {"id":"f2","source":"wait","target":"review"},
                          {"id":"f3","source":"review","target":"end"}]}
                """, bpmnXml(key, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:intermediateCatchEvent id="wait" name="Wait">
                    <bpmn:messageEventDefinition id="wait_def0" messageRef="Message_goMsg"/>
                    <bpmn:timerEventDefinition id="wait_def1">
                      <bpmn:timeDuration>PT1H</bpmn:timeDuration>
                    </bpmn:timerEventDefinition>
                  </bpmn:intermediateCatchEvent>
                  <bpmn:userTask id="review" name="Review"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="wait" targetRef="review"/>
                  <bpmn:sequenceFlow id="f3" sourceRef="review" targetRef="end"/>
                """, "<bpmn:message id=\"Message_goMsg\" name=\"goMsg\"/>"));
        deploy("bpmn", key);

        // Message branch wins.
        String byMessage = startBpmn(key, "{}");
        assertThat(tasks(byMessage)).isEmpty();
        runtimeService.messageEventReceived("goMsg",
                executionAt(byMessage, "wait"));
        assertThat(tasks(byMessage)).containsExactly("review");

        // Timer branch wins on a second instance.
        String byTimer = startBpmn(key, "{}");
        fireTimerJob(byTimer);
        assertThat(tasks(byTimer)).containsExactly("review");
    }

    @Test
    void parallelMultipleCatchWaitsForAllTriggers() throws Exception {
        String key = "parallelCatch" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"wait","type":"parallelMultipleCatch","label":"Wait",
                   "props":{"eventDefinitions":"message:bothMsg; signal:bothSignal"}},
                  {"id":"review","type":"userTask","label":"Review","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"wait"},
                          {"id":"f2","source":"wait","target":"review"},
                          {"id":"f3","source":"review","target":"end"}]}
                """, bpmnXml(key, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:intermediateCatchEvent id="wait" name="Wait" parallelMultiple="true">
                    <bpmn:messageEventDefinition id="wait_def0" messageRef="Message_bothMsg"/>
                    <bpmn:signalEventDefinition id="wait_def1" signalRef="Signal_bothSignal"/>
                  </bpmn:intermediateCatchEvent>
                  <bpmn:userTask id="review" name="Review"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="wait" targetRef="review"/>
                  <bpmn:sequenceFlow id="f3" sourceRef="review" targetRef="end"/>
                """, """
                  <bpmn:message id="Message_bothMsg" name="bothMsg"/>
                  <bpmn:signal id="Signal_bothSignal" name="bothSignal"/>
                """));
        deploy("bpmn", key);
        String instance = startBpmn(key, "{}");
        runtimeService.signalEventReceived("bothSignal");
        // Signal alone is not enough: still waiting for the message.
        assertThat(tasks(instance)).isEmpty();
        runtimeService.messageEventReceived("bothMsg",
                executionAt(instance, "wait"));
        assertThat(tasks(instance)).containsExactly("review");
    }

    @Test
    void multipleStartAndBoundaryCompile() throws Exception {
        String startKey = "multiStart" + System.nanoTime();
        saveModeling("bpmn", startKey, """
                {"nodes":[
                  {"id":"start","type":"multipleStart","label":"Start",
                   "props":{"eventDefinitions":"message:beginMsg; timer:PT2H"}},
                  {"id":"review","type":"userTask","label":"Review","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"review"},
                          {"id":"f2","source":"review","target":"end"}]}
                """, bpmnXml(startKey, """
                  <bpmn:startEvent id="start" name="Start">
                    <bpmn:messageEventDefinition id="start_def0" messageRef="Message_beginMsg"/>
                    <bpmn:timerEventDefinition id="start_def1">
                      <bpmn:timeDuration>PT2H</bpmn:timeDuration>
                    </bpmn:timerEventDefinition>
                  </bpmn:startEvent>
                  <bpmn:userTask id="review" name="Review"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                """, "<bpmn:message id=\"Message_beginMsg\" name=\"beginMsg\"/>"));
        deploy("bpmn", startKey);
        var started = runtimeService.startProcessInstanceByMessage("beginMsg");
        assertThat(tasks(started.getId())).containsExactly("review");

        String boundaryKey = "multiBoundary" + System.nanoTime();
        saveModeling("bpmn", boundaryKey, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"work","type":"userTask","label":"Work","props":{}},
                  {"id":"bound","type":"multipleBoundary","label":"Bound",
                   "props":{"hostId":"work",
                            "eventDefinitions":"timer:PT1H; message:boundMsg"}},
                  {"id":"escalated","type":"userTask","label":"Escalated","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"work"},
                          {"id":"f2","source":"work","target":"end"},
                          {"id":"f3","source":"bound","target":"escalated"},
                          {"id":"f4","source":"escalated","target":"end"}]}
                """, bpmnXml(boundaryKey, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:userTask id="work" name="Work"/>
                  <bpmn:boundaryEvent id="bound" name="Bound" attachedToRef="work" cancelActivity="true">
                    <bpmn:timerEventDefinition id="bound_def0">
                      <bpmn:timeDuration>PT1H</bpmn:timeDuration>
                    </bpmn:timerEventDefinition>
                    <bpmn:messageEventDefinition id="bound_def1" messageRef="Message_boundMsg"/>
                  </bpmn:boundaryEvent>
                  <bpmn:userTask id="escalated" name="Escalated"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                  <bpmn:sequenceFlow id="f3" sourceRef="bound" targetRef="escalated"/>
                  <bpmn:sequenceFlow id="f4" sourceRef="escalated" targetRef="end"/>
                """, "<bpmn:message id=\"Message_boundMsg\" name=\"boundMsg\"/>"));
        deploy("bpmn", boundaryKey);
        String instance = startBpmn(boundaryKey, "{}");
        assertThat(tasks(instance)).containsExactly("work");
        runtimeService.messageEventReceived("boundMsg",
                messageExecution(instance, "boundMsg"));
        // Interrupting: work is gone, escalation path is active.
        assertThat(tasks(instance)).containsExactly("escalated");
    }

    @Test
    void multipleCatchWithErrorDefinitionBlocksDeployClearly()
            throws Exception {
        String key = "multiBad" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"wait","type":"multipleCatch","label":"Wait",
                   "props":{"eventDefinitions":"error:BOOM; message:goMsg"}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"wait"},
                          {"id":"f2","source":"wait","target":"end"}]}
                """, bpmnXml(key, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:intermediateCatchEvent id="wait" name="Wait">
                    <bpmn:errorEventDefinition id="wait_def0" errorRef="Error_boom"/>
                    <bpmn:messageEventDefinition id="wait_def1" messageRef="Message_goMsg"/>
                  </bpmn:intermediateCatchEvent>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="wait" targetRef="end"/>
                """, """
                  <bpmn:message id="Message_goMsg" name="goMsg"/>
                  <bpmn:error id="Error_boom" name="BOOM" errorCode="BOOM"/>
                """));
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString(
                                "cannot compile on a multiplecatch")));
    }

    // --- complex gateway ---

    @Test
    void complexGatewayJoinCountsTokensAndSplitGates() throws Exception {
        String key = "complexJoin" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"fork","type":"parallelGateway","label":"Fork","props":{}},
                  {"id":"a","type":"userTask","label":"A","props":{}},
                  {"id":"b","type":"userTask","label":"B","props":{}},
                  {"id":"join","type":"complexGateway","label":"Join",
                   "props":{"activationCondition":"${nrOfIncomingTokens >= 2}"}},
                  {"id":"review","type":"userTask","label":"Review","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"fork"},
                          {"id":"f2","source":"fork","target":"a"},
                          {"id":"f3","source":"fork","target":"b"},
                          {"id":"f4","source":"a","target":"join"},
                          {"id":"f5","source":"b","target":"join"},
                          {"id":"f6","source":"join","target":"review"},
                          {"id":"f7","source":"review","target":"end"}]}
                """, bpmnXml(key, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:parallelGateway id="fork"/>
                  <bpmn:userTask id="a" name="A"/>
                  <bpmn:userTask id="b" name="B"/>
                  <bpmn:complexGateway id="join" name="Join">
                    <bpmn:activationCondition>${nrOfIncomingTokens >= 2}</bpmn:activationCondition>
                  </bpmn:complexGateway>
                  <bpmn:userTask id="review" name="Review"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="fork"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="fork" targetRef="a"/>
                  <bpmn:sequenceFlow id="f3" sourceRef="fork" targetRef="b"/>
                  <bpmn:sequenceFlow id="f4" sourceRef="a" targetRef="join"/>
                  <bpmn:sequenceFlow id="f5" sourceRef="b" targetRef="join"/>
                  <bpmn:sequenceFlow id="f6" sourceRef="join" targetRef="review"/>
                  <bpmn:sequenceFlow id="f7" sourceRef="review" targetRef="end"/>
                """, ""));
        deploy("bpmn", key);
        String instance = startBpmn(key, "{}");
        completeTask(instance, "a");
        // First arrival does not activate the join yet.
        assertThat(tasks(instance)).containsExactly("b");
        completeTask(instance, "b");
        assertThat(tasks(instance)).containsExactly("review");

        String splitKey = "complexSplit" + System.nanoTime();
        saveModeling("bpmn", splitKey, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"gate","type":"complexGateway","label":"Gate",
                   "props":{"activationCondition":"${amount > 100}"}},
                  {"id":"review","type":"userTask","label":"Review","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"gate"},
                          {"id":"f2","source":"gate","target":"review","condition":"${approved}"},
                          {"id":"f3","source":"gate","target":"end"}]}
                """, bpmnXml(splitKey, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:complexGateway id="gate" name="Gate" default="f3">
                    <bpmn:activationCondition>${amount > 100}</bpmn:activationCondition>
                  </bpmn:complexGateway>
                  <bpmn:userTask id="review" name="Review"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="gate"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="gate" targetRef="review">
                    <bpmn:conditionExpression>${approved}</bpmn:conditionExpression>
                  </bpmn:sequenceFlow>
                  <bpmn:sequenceFlow id="f3" sourceRef="gate" targetRef="end"/>
                """, ""));
        deploy("bpmn", splitKey);
        String small = startBpmn(splitKey,
                "{\"variables\":{\"amount\":50,\"approved\":true}}");
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(small).singleResult()).isNull();
        String big = startBpmn(splitKey,
                "{\"variables\":{\"amount\":200,\"approved\":true}}");
        assertThat(tasks(big)).containsExactly("review");

        String badKey = "complexBad" + System.nanoTime();
        saveModeling("bpmn", badKey, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"gate","type":"complexGateway","label":"Gate",
                   "props":{"activationCondition":"${nrOfMagicTokens >= 2}"}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"gate"},
                          {"id":"f2","source":"gate","target":"end"}]}
                """, bpmnXml(badKey, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:complexGateway id="gate" name="Gate">
                    <bpmn:activationCondition>${nrOfMagicTokens >= 2}</bpmn:activationCondition>
                  </bpmn:complexGateway>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="gate"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="gate" targetRef="end"/>
                """, ""));
        mockMvc.perform(post(BASE + "/bpmn/" + badKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString(
                                "BPMN_COMPLEX_GATEWAY_NOT_COMPILABLE")));
    }

    // --- choreography / conversation ---

    @Test
    void choreographyCompilesToSendReceivePair()
            throws Exception {
        String key = "choreo" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"t1","type":"choreographyTask","label":"Request loan",
                   "props":{"participantName":"Customer","messageName":"loanRequested"}},
                  {"id":"t2","type":"choreographyTask","label":"Approve",
                   "props":{"participantName":"Bank","messageName":"loanApproved"}}],
                 "edges":[{"id":"f1","source":"t1","target":"t2"}]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                  id="Definitions_%s" targetNamespace="http://example.com/spike">
                  <bpmn:choreography id="%s_choreography" name="Loan choreography">
                    <bpmn:participant id="ChoreoParticipant_Customer" name="Customer"/>
                    <bpmn:participant id="ChoreoParticipant_Bank" name="Bank"/>
                    <bpmn:choreographyTask id="t1" name="Request loan"
                        initiatingParticipantRef="ChoreoParticipant_Customer"
                        participantRef="ChoreoParticipant_Customer"/>
                    <bpmn:choreographyTask id="t2" name="Approve"
                        initiatingParticipantRef="ChoreoParticipant_Bank"
                        participantRef="ChoreoParticipant_Bank"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="t1" targetRef="t2"/>
                  </bpmn:choreography>
                  <bpmn:process id="%s" name="%s" isExecutable="true"/>
                </bpmn:definitions>
                """.formatted(key, key, key, key));
        deploy("bpmn", key);
        String instance = startBpmn(key, "{}");
        // Send ran for real and recorded the exchange; token waits at
        // the receive task for the external delivery.
        assertThat(runtimeService.getVariable(instance, "__choreo_t1_sent"))
                .isEqualTo("loanRequested");
        assertThat(runtimeService.getVariable(instance,
                "__choreo_t1_participant")).isEqualTo("Customer");
        runtimeService.messageEventReceived("loanRequested",
                executionAt(instance, "t1_receive"));
        assertThat(runtimeService.getVariable(instance, "__choreo_t2_sent"))
                .isEqualTo("loanApproved");
        runtimeService.messageEventReceived("loanApproved",
                executionAt(instance, "t2_receive"));
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance).singleResult()).isNull();
        assertThat(historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instance).singleResult().getEndTime())
                .isNotNull();

    }

    @Test
    void conversationOverlayDeploysAndGroupedExchangeRuns()
            throws Exception {
        String key = "conversation" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"wait","type":"intermediateMessage","label":"Approved",
                   "props":{"messageName":"loanApproved"}},
                  {"id":"review","type":"userTask","label":"Review","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}},
                  {"id":"conv","type":"conversation","label":"Loan talk",
                   "props":{"participantName":"Bank, Customer",
                            "messageFlowRefs":"mf1"}},
                  {"id":"subConv","type":"subConversation","label":"Docs",
                   "props":{}},
                  {"id":"conv2","type":"conversation","label":"Upload",
                   "props":{"parentId":"subConv"}},
                  {"id":"callConv","type":"callConversation","label":"Support",
                   "props":{"calledElement":"supportCollaboration"}}],
                 "edges":[{"id":"f1","source":"start","target":"wait"},
                          {"id":"f2","source":"wait","target":"review"},
                          {"id":"f3","source":"review","target":"end"},
                          {"id":"mf1","source":"wait","target":"review",
                           "kind":"message","messageName":"loanApproved"},
                          {"id":"v1","source":"conv","target":"callConv",
                           "kind":"conversationLink"}]}
                """, bpmnXml(key, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:intermediateCatchEvent id="wait" name="Approved">
                    <bpmn:messageEventDefinition id="wait_def"
                        messageRef="Message_loanApproved"/>
                  </bpmn:intermediateCatchEvent>
                  <bpmn:userTask id="review" name="Review"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="wait" targetRef="review"/>
                  <bpmn:sequenceFlow id="f3" sourceRef="review" targetRef="end"/>
                """, """
                  <bpmn:message id="Message_loanApproved" name="loanApproved"/>
                  <bpmn:collaboration id="Collaboration_1">
                    <bpmn:participant id="Participant_Bank" name="Bank"/>
                    <bpmn:participant id="Participant_Customer" name="Customer"/>
                    <bpmn:messageFlow id="mf1" name="loanApproved"
                        sourceRef="Participant_Bank" targetRef="wait"
                        messageRef="Message_loanApproved"/>
                    <bpmn:conversation id="conv" name="Loan talk">
                      <bpmn:participantRef>Participant_Bank</bpmn:participantRef>
                      <bpmn:participantRef>Participant_Customer</bpmn:participantRef>
                      <bpmn:messageFlowRefs>mf1</bpmn:messageFlowRefs>
                    </bpmn:conversation>
                    <bpmn:subConversation id="subConv" name="Docs">
                      <bpmn:conversation id="conv2" name="Upload"/>
                    </bpmn:subConversation>
                    <bpmn:callConversation id="callConv" name="Support"
                        calledCollaborationRef="supportCollaboration"/>
                    <bpmn:conversationLink id="v1" sourceRef="conv"
                        targetRef="Participant_Bank"/>
                    <bpmn:conversationLink id="v2" sourceRef="conv"
                        targetRef="callConv"/>
                  </bpmn:collaboration>
                  <bpmn:globalConversation id="supportCollaboration"
                      name="supportCollaboration">
                    <bpmn:participant id="Participant_Support" name="Support"/>
                  </bpmn:globalConversation>
                """));
        deploy("bpmn", key);
        // Grouping metadata survives in the deployed definition.
        // Deploy publishes blank + explicit-default tenant copies;
        // the query must name its tenant or it returns both.
        var definition = repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(key)
                .processDefinitionTenantId("default")
                .latestVersion().singleResult();
        var model = repositoryService.getBpmnModel(definition.getId());
        var groupings = model.getMainProcess().getExtensionElements()
                .getOrDefault("conversation", List.of());
        assertThat(groupings).extracting(element ->
                        element.getAttributeValue(null, "conversationId"))
                .contains("conv", "subConv", "conv2", "callConv");
        var conv = groupings.stream()
                .filter(element -> "conv".equals(
                        element.getAttributeValue(null, "conversationId")))
                .findFirst().orElseThrow();
        assertThat(conv.getAttributeValue(null, "messageFlowRefs"))
                .isEqualTo("mf1");
        assertThat(conv.getAttributeValue(null, "participants"))
                .contains("Bank").contains("Customer");
        // The grouped exchange itself executes for real.
        String instance = startBpmn(key, "{}");
        assertThat(tasks(instance)).isEmpty();
        runtimeService.messageEventReceived("loanApproved",
                executionAt(instance, "wait"));
        assertThat(tasks(instance)).containsExactly("review");
        completeTask(instance, "review");
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance).singleResult()).isNull();
    }

    @Test
    void pureAndDanglingConversationShapesBlockDeploy() throws Exception {
        // Pure conversation diagram: grouping only, nothing to run.
        String pureKey = "pureConversation" + System.nanoTime();
        saveModeling("bpmn", pureKey, """
                {"nodes":[
                  {"id":"conv","type":"conversation","label":"Loan talk",
                   "props":{"participantName":"Bank, Customer"}}],
                 "edges":[]}
                """, bpmnXml(pureKey, "", """
                  <bpmn:collaboration id="Collaboration_1">
                    <bpmn:participant id="Participant_Bank" name="Bank"/>
                    <bpmn:participant id="Participant_Customer" name="Customer"/>
                    <bpmn:conversation id="conv" name="Loan talk">
                      <bpmn:participantRef>Participant_Bank</bpmn:participantRef>
                    </bpmn:conversation>
                    <bpmn:conversationLink id="v1" sourceRef="conv"
                        targetRef="Participant_Customer"/>
                  </bpmn:collaboration>
                """));
        mockMvc.perform(post(BASE + "/bpmn/" + pureKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString(
                                "pure conversation diagram")))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString(
                                "pure conversation diagram")));

        // Dangling grouped message flow: exchange not modeled.
        String danglingKey = "danglingConversation" + System.nanoTime();
        saveModeling("bpmn", danglingKey, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}},
                  {"id":"conv","type":"conversation","label":"Loan talk",
                   "props":{"messageFlowRefs":"mfMissing"}}],
                 "edges":[{"id":"f1","source":"start","target":"end"}]}
                """, bpmnXml(danglingKey, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="end"/>
                """, """
                  <bpmn:collaboration id="Collaboration_1">
                    <bpmn:conversation id="conv" name="Loan talk">
                      <bpmn:messageFlowRef>mfMissing</bpmn:messageFlowRef>
                    </bpmn:conversation>
                  </bpmn:collaboration>
                """));
        mockMvc.perform(post(BASE + "/bpmn/" + danglingKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("mfMissing")));

        // Call conversation to a collaboration not in the model.
        String callKey = "callConversation" + System.nanoTime();
        saveModeling("bpmn", callKey, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}},
                  {"id":"callConv","type":"callConversation","label":"Support",
                   "props":{"calledElement":"missingCollaboration"}}],
                 "edges":[{"id":"f1","source":"start","target":"end"}]}
                """, bpmnXml(callKey, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="end"/>
                """, """
                  <bpmn:collaboration id="Collaboration_1">
                    <bpmn:callConversation id="callConv" name="Support"
                        calledCollaborationRef="missingCollaboration"/>
                  </bpmn:collaboration>
                """));
        mockMvc.perform(post(BASE + "/bpmn/" + callKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString(
                                "missingCollaboration")));
    }

    // --- case file ---

    @Test
    void caseFileItemCompilesToVariableListenerAndEnforcer()
            throws Exception {
        String key = "caseFile" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"review","type":"humanTask","label":"Review",
                   "props":{"assignee":"olivia"}},
                  {"id":"doc","type":"caseFileItem","label":"Doc",
                   "props":{"multiplicity":"ExactlyOne"}},
                  {"id":"afterDoc","type":"humanTask","label":"After doc",
                   "props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"doc",
                           "target":"afterDoc","standardEvent":"create"}],
                 "sentries":[]}
                """, cmmnXml(key, """
                  <caseFileModel id="caseFileModel">
                    <caseFileItem id="doc" name="Doc" multiplicity="ExactlyOne"
                                  definitionRef="doc_definition"/>
                  </caseFileModel>
                  <casePlanModel id="plan" name="Plan" autoComplete="true">
                    <planItem id="pi_review" definitionRef="review"/>
                    <planItem id="pi_afterDoc" definitionRef="afterDoc">
                      <entryCriterion id="ec_afterDoc" sentryRef="e1"/>
                    </planItem>
                    <sentry id="e1">
                      <caseFileItemOnPart id="on_doc" sourceRef="doc">
                        <standardEvent>create</standardEvent>
                      </caseFileItemOnPart>
                    </sentry>
                    <humanTask id="review" name="Review" flowable:assignee="olivia"/>
                    <humanTask id="afterDoc" name="After doc" flowable:assignee="olivia"/>
                  </casePlanModel>
                """, """
                  <caseFileItemDefinition id="doc_definition" name="Doc"/>
                """));
        deploy("cmmn", key);
        String caseId = startCmmn(key, "{\"variables\":{}}");
        JsonNode view = caseView(caseId);
        // Init enforcer created the ExactlyOne variable, the create
        // listener fired the sentry, afterDoc is active.
        assertThat(view.path("variables").has("doc")).isTrue();
        // Sentry fired: afterDoc left waiting (human tasks land in
        // available and start explicitly in CMMN).
        assertThat(planItemState(view, "afterDoc")).isEqualTo("available");
        assertThat(planItemState(view, "review")).isEqualTo("active");
        cmmnRuntimeService.enablePlanItemInstance(
                planItemInstanceId(view, "afterDoc"));
        cmmnRuntimeService.startPlanItemInstance(
                planItemInstanceId(view, "afterDoc"));
        assertThat(planItemState(caseView(caseId), "afterDoc"))
                .isEqualTo("active");
        completeCaseTask(caseId, "review");
        completeCaseTask(caseId, "afterDoc");
        assertThat(cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseId).singleResult()).isNull();

        // Multiplicity shape is enforced at start: a collection for an
        // ExactlyOne item fails instead of being accepted silently.
        mockMvc.perform(post(BASE + "/cmmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"doc\":[1,2]}}"))
                .andExpect(status().isUnprocessableEntity());

        // Delete transition has no variable-listener equivalent: block.
        String deleteKey = "caseFileDelete" + System.nanoTime();
        saveModeling("cmmn", deleteKey, """
                {"nodes":[
                  {"id":"doc","type":"caseFileItem","label":"Doc","props":{}},
                  {"id":"after","type":"humanTask","label":"After",
                   "props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"doc",
                           "target":"after","standardEvent":"delete"}],
                 "sentries":[]}
                """, cmmnXml(deleteKey, """
                  <caseFileModel id="caseFileModel">
                    <caseFileItem id="doc" name="Doc"/>
                  </caseFileModel>
                  <casePlanModel id="plan" name="Plan" autoComplete="true">
                    <planItem id="pi_after" definitionRef="after">
                      <entryCriterion id="ec_after" sentryRef="e1"/>
                    </planItem>
                    <sentry id="e1">
                      <caseFileItemOnPart id="on_doc" sourceRef="doc">
                        <standardEvent>delete</standardEvent>
                      </caseFileItemOnPart>
                    </sentry>
                    <humanTask id="after" name="After" flowable:assignee="olivia"/>
                  </casePlanModel>
                """, ""));
        mockMvc.perform(post(BASE + "/cmmn/" + deleteKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("delete")));
    }

    @Test
    void caseFileUpdateTransitionFiresOnVariableUpdate() throws Exception {
        String key = "caseFileUpdate" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"review","type":"humanTask","label":"Review",
                   "props":{"assignee":"olivia"}},
                  {"id":"note","type":"caseFileItem","label":"Note",
                   "props":{"multiplicity":"ZeroOrOne"}},
                  {"id":"afterNote","type":"humanTask","label":"After note",
                   "props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"note",
                           "target":"afterNote","standardEvent":"update"}],
                 "sentries":[]}
                """, cmmnXml(key, """
                  <caseFileModel id="caseFileModel">
                    <caseFileItem id="note" name="Note" multiplicity="ZeroOrOne"/>
                  </caseFileModel>
                  <casePlanModel id="plan" name="Plan" autoComplete="true">
                    <planItem id="pi_review" definitionRef="review"/>
                    <planItem id="pi_afterNote" definitionRef="afterNote">
                      <entryCriterion id="ec_afterNote" sentryRef="e1"/>
                    </planItem>
                    <sentry id="e1">
                      <caseFileItemOnPart id="on_note" sourceRef="note">
                        <standardEvent>update</standardEvent>
                      </caseFileItemOnPart>
                    </sentry>
                    <humanTask id="review" name="Review" flowable:assignee="olivia"/>
                    <humanTask id="afterNote" name="After note" flowable:assignee="olivia"/>
                  </casePlanModel>
                """, ""));
        deploy("cmmn", key);
        String caseId = startCmmn(key, "{\"variables\":{}}");
        assertThat(planItemState(caseView(caseId), "afterNote"))
                .isNotEqualTo("active");
        cmmnRuntimeService.setVariable(caseId, "note", "first");
        cmmnRuntimeService.setVariable(caseId, "note", "second");
        assertThat(planItemState(caseView(caseId), "afterNote"))
                .isEqualTo("available");
    }

    // --- deep simulation ---

    @Test
    void simulationCallActivityStartsChildProcessForReal()
            throws Exception {
        String childKey = "simChild" + System.nanoTime();
        saveModeling("bpmn", childKey, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"childReview","type":"userTask","label":"Child review","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"childReview"},
                          {"id":"f2","source":"childReview","target":"end"}]}
                """, bpmnXml(childKey, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:userTask id="childReview" name="Child review"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="childReview"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="childReview" targetRef="end"/>
                """, ""));
        String parentKey = "simParent" + System.nanoTime();
        saveModeling("bpmn", parentKey, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"call","type":"callActivity","label":"Call child",
                   "props":{"calledElement":"%s"}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"call"},
                          {"id":"f2","source":"call","target":"end"}]}
                """.formatted(childKey), bpmnXml(parentKey, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:callActivity id="call" name="Call child"
                      calledElement="%s"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="call"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="call" targetRef="end"/>
                """.formatted(childKey), ""));

        JsonNode state = simStep("bpmn", parentKey,
                Map.of("variables", Map.of("amount", 42)));
        state = simStep("bpmn", parentKey, echo(state, "step"));
        assertThat(texts(state.path("tokens"))).containsExactly("call");
        // Step into the call activity: child process starts for real
        // and the token waits while the child user task is open.
        state = simStep("bpmn", parentKey, echo(state, "step"));
        assertThat(texts(state.path("tokens"))).containsExactly("call");
        assertThat(state.path("variables").path("__sim_call_status")
                .asText()).isEqualTo("running");
        String childInstance = state.path("variables")
                .path("__sim_call_instanceId").asText();
        assertThat(childInstance).isNotBlank();
        assertThat(tasks(childInstance)).containsExactly("childReview");
        assertThat(runtimeService.getVariable(childInstance, "amount"))
                .isEqualTo(42);
        // Polling step: still running, no second child started.
        state = simStep("bpmn", parentKey, echo(state, "step"));
        assertThat(state.path("variables").path("__sim_call_instanceId")
                .asText()).isEqualTo(childInstance);
        // Complete action completes the child task with the simulation
        // variables; child ends and its variables merge back.
        Map<String, Object> complete = echo(state, "complete", "call");
        complete.put("setVariables", Map.of("childDone", true));
        state = simStep("bpmn", parentKey, complete);
        assertThat(texts(state.path("tokens"))).containsExactly("end");
        assertThat(state.path("variables").path("__sim_call_status")
                .asText()).isEqualTo("completed");
        assertThat(state.path("variables").path("childDone").asBoolean())
                .isTrue();
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(childInstance).singleResult()).isNull();
    }

    @Test
    void simulationProcessAndCaseTaskStartChildModelsForReal()
            throws Exception {
        String childProcessKey = "simProcChild" + System.nanoTime();
        saveModeling("bpmn", childProcessKey, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"childReview","type":"userTask","label":"Child review","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"childReview"},
                          {"id":"f2","source":"childReview","target":"end"}]}
                """, bpmnXml(childProcessKey, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:userTask id="childReview" name="Child review"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="childReview"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="childReview" targetRef="end"/>
                """, ""));
        String childCaseKey = "simCaseChild" + System.nanoTime();
        saveModeling("cmmn", childCaseKey, """
                {"nodes":[
                  {"id":"childHuman","type":"humanTask","label":"Child human",
                   "props":{"assignee":"olivia"}}],
                 "edges":[],"sentries":[]}
                """, cmmnXml(childCaseKey, """
                  <casePlanModel id="plan" name="Plan" autoComplete="true">
                    <planItem id="pi_childHuman" definitionRef="childHuman"/>
                    <humanTask id="childHuman" name="Child human"
                               flowable:assignee="olivia"/>
                  </casePlanModel>
                """, ""));
        String caseKey = "simCaseParent" + System.nanoTime();
        saveModeling("cmmn", caseKey, """
                {"nodes":[
                  {"id":"proc","type":"processTask","label":"Run process",
                   "props":{"processKey":"%s"}},
                  {"id":"subCase","type":"caseTask","label":"Run case",
                   "props":{"caseKey":"%s"}}],
                 "edges":[],"sentries":[],"caseProps":{}}
                """.formatted(childProcessKey, childCaseKey),
                cmmnXml(caseKey, """
                  <casePlanModel id="plan" name="Plan" autoComplete="true">
                    <planItem id="pi_proc" definitionRef="proc"/>
                    <planItem id="pi_subCase" definitionRef="subCase"/>
                    <processTask id="proc" name="Run process"
                                 flowable:processRef="%s"/>
                    <caseTask id="subCase" name="Run case"
                              flowable:caseRef="%s"/>
                  </casePlanModel>
                  """.formatted(childProcessKey, childCaseKey), ""));

        // Children start for real from their deployed definitions;
        // simulation/start never deploy implicitly (wave1 runtime-1).
        mockMvc.perform(post(BASE + "/bpmn/" + childProcessKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/cmmn/" + childCaseKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk());
        JsonNode state = simStep("cmmn", caseKey,
                Map.of("variables", Map.of("amount", 7)));
        assertThat(state.path("status").path("proc").asText())
                .isEqualTo("active");
        // Step runs both auto tasks: children start for real and both
        // plan items stay active while the children wait.
        state = simStep("cmmn", caseKey, echo(state, "step"));
        assertThat(state.path("status").path("proc").asText())
                .isEqualTo("active");
        assertThat(state.path("status").path("subCase").asText())
                .isEqualTo("active");
        assertThat(state.path("variables").path("__sim_proc_status")
                .asText()).isEqualTo("running");
        assertThat(state.path("variables").path("__sim_subCase_status")
                .asText()).isEqualTo("running");
        String childProcess = state.path("variables")
                .path("__sim_proc_instanceId").asText();
        String childCase = state.path("variables")
                .path("__sim_subCase_instanceId").asText();
        assertThat(tasks(childProcess)).containsExactly("childReview");
        assertThat(cmmnTaskService.createTaskQuery()
                .caseInstanceId(childCase).list()).hasSize(1);

        Map<String, Object> triggerProc = echo(state, "trigger", "proc");
        triggerProc.put("setVariables", Map.of("procDone", true));
        state = simStep("cmmn", caseKey, triggerProc);
        assertThat(state.path("status").path("proc").asText())
                .isEqualTo("completed");
        assertThat(state.path("variables").path("procDone").asBoolean())
                .isTrue();

        Map<String, Object> triggerCase = echo(state, "trigger", "subCase");
        triggerCase.put("setVariables", Map.of("caseDone", true));
        state = simStep("cmmn", caseKey, triggerCase);
        assertThat(state.path("status").path("subCase").asText())
                .isEqualTo("completed");
        assertThat(state.path("variables").path("caseDone").asBoolean())
                .isTrue();
        assertThat(state.path("done").asBoolean()).isTrue();
    }

    @Test
    void parallelMultipleBoundaryNonInterruptingJoins() throws Exception {
        String key = "parallelBoundary" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start","props":{}},
                  {"id":"work","type":"userTask","label":"Work","props":{}},
                  {"id":"bound","type":"multipleBoundary","label":"Bound",
                   "props":{"hostId":"work","cancelActivity":false,
                            "eventDefinitions":"timer:PT1H; message:parBoundMsg"}},
                  {"id":"escalated","type":"userTask","label":"Escalated","props":{}},
                  {"id":"end","type":"endEvent","label":"End","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"work"},
                          {"id":"f2","source":"work","target":"end"},
                          {"id":"f3","source":"bound","target":"escalated"},
                          {"id":"f4","source":"escalated","target":"end"}]}
                """, bpmnXml(key, """
                  <bpmn:startEvent id="start"/>
                  <bpmn:userTask id="work" name="Work"/>
                  <bpmn:boundaryEvent id="bound" name="Bound" attachedToRef="work"
                      cancelActivity="false" parallelMultiple="true">
                    <bpmn:timerEventDefinition id="bound_def0">
                      <bpmn:timeDuration>PT1H</bpmn:timeDuration>
                    </bpmn:timerEventDefinition>
                    <bpmn:messageEventDefinition id="bound_def1" messageRef="Message_parBoundMsg"/>
                  </bpmn:boundaryEvent>
                  <bpmn:userTask id="escalated" name="Escalated"/>
                  <bpmn:endEvent id="end"/>
                  <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <bpmn:sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
                  <bpmn:sequenceFlow id="f3" sourceRef="bound" targetRef="escalated"/>
                  <bpmn:sequenceFlow id="f4" sourceRef="escalated" targetRef="end"/>
                """, "<bpmn:message id=\"Message_parBoundMsg\" name=\"parBoundMsg\"/>"));
        deploy("bpmn", key);
        String instance = startBpmn(key, "{}");
        runtimeService.messageEventReceived("parBoundMsg",
                messageExecution(instance, "parBoundMsg"));
        // Message alone does not pass the parallel join; host runs on.
        assertThat(tasks(instance)).containsExactly("work");
        fireTimerJob(instance);
        assertThat(tasks(instance)).containsExactlyInAnyOrder(
                "work", "escalated");
    }

    @Test
    void subAndCallChoreographyCompile() throws Exception {
        String key = "subChoreo" + System.nanoTime();
        saveModeling("bpmn", key, """
                {"nodes":[
                  {"id":"sub","type":"subChoreography","label":"Exchange",
                   "props":{"participantName":"Bank"}},
                  {"id":"t1","type":"choreographyTask","label":"Send doc",
                   "props":{"parentId":"sub","participantName":"Bank",
                            "messageName":"docSent"}}],
                 "edges":[]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                  id="Definitions_%s" targetNamespace="http://example.com/spike">
                  <bpmn:choreography id="%s_choreography" name="Choreography">
                    <bpmn:participant id="ChoreoParticipant_Bank" name="Bank"/>
                    <bpmn:subChoreography id="sub" name="Exchange"
                        initiatingParticipantRef="ChoreoParticipant_Bank"
                        participantRef="ChoreoParticipant_Bank">
                      <bpmn:choreographyTask id="t1" name="Send doc"
                          initiatingParticipantRef="ChoreoParticipant_Bank"
                          participantRef="ChoreoParticipant_Bank"/>
                    </bpmn:subChoreography>
                  </bpmn:choreography>
                  <bpmn:process id="%s" name="%s" isExecutable="true"/>
                </bpmn:definitions>
                """.formatted(key, key, key, key));
        deploy("bpmn", key);
        String instance = startBpmn(key, "{}");
        assertThat(runtimeService.getVariable(instance, "__choreo_t1_sent"))
                .isEqualTo("docSent");
        runtimeService.messageEventReceived("docSent",
                executionAt(instance, "t1_receive"));
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(instance).singleResult()).isNull();

        String callKey = "callChoreo" + System.nanoTime();
        saveModeling("bpmn", callKey, """
                {"nodes":[
                  {"id":"call","type":"callChoreography","label":"Call exchange",
                   "props":{"participantName":"Bank",
                            "calledElement":"calledExchange"}}],
                 "edges":[]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                  id="Definitions_%s" targetNamespace="http://example.com/spike">
                  <bpmn:choreography id="%s_choreography" name="Choreography">
                    <bpmn:participant id="ChoreoParticipant_Bank" name="Bank"/>
                    <bpmn:callChoreography id="call" name="Call exchange"
                        calledChoreographyRef="calledExchange"
                        initiatingParticipantRef="ChoreoParticipant_Bank"
                        participantRef="ChoreoParticipant_Bank"/>
                  </bpmn:choreography>
                  <bpmn:choreography id="calledExchange" name="Called exchange">
                    <bpmn:participant id="ChoreoParticipant_Customer" name="Customer"/>
                    <bpmn:choreographyTask id="ct1" name="Confirm"
                        initiatingParticipantRef="ChoreoParticipant_Customer"
                        participantRef="ChoreoParticipant_Customer"/>
                  </bpmn:choreography>
                  <bpmn:process id="%s" name="%s" isExecutable="true"/>
                </bpmn:definitions>
                """.formatted(callKey, callKey, callKey, callKey));
        deploy("bpmn", callKey);
        String callInstance = startBpmn(callKey, "{}");
        // Called choreography runs as a child process; its send ran
        // with the task name as message (no graph messageName).
        var child = runtimeService.createProcessInstanceQuery()
                .superProcessInstanceId(callInstance).singleResult();
        assertThat(child).isNotNull();
        assertThat(runtimeService.getVariable(child.getId(),
                "__choreo_ct1_sent")).isEqualTo("Confirm");
        runtimeService.messageEventReceived("Confirm",
                executionAt(child.getId(), "ct1_receive"));
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(callInstance).singleResult()).isNull();
    }

    @Test
    void caseFileTargetSentryUpsertsVariable() throws Exception {
        String key = "caseFileTarget" + System.nanoTime();
        saveModeling("cmmn", key, """
                {"nodes":[
                  {"id":"review","type":"humanTask","label":"Review",
                   "props":{"assignee":"olivia"}},
                  {"id":"doc","type":"caseFileItem","label":"Doc",
                   "props":{"multiplicity":"ZeroOrOne"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"review",
                           "target":"doc","standardEvent":"complete"}],
                 "sentries":[]}
                """, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:sr="http://orchestrate.example/sr"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="%s">
                    <caseFileModel id="caseFileModel">
                      <caseFileItem id="doc" name="Doc" multiplicity="ZeroOrOne"/>
                    </caseFileModel>
                    <casePlanModel id="plan" name="Plan" autoComplete="true">
                      <planItem id="pi_review" definitionRef="review"/>
                      <sentry id="e1">
                        <extensionElements>
                          <sr:reference sentryTargetId="doc"/>
                        </extensionElements>
                        <planItemOnPart id="on_review" sourceRef="pi_review">
                          <standardEvent>complete</standardEvent>
                        </planItemOnPart>
                      </sentry>
                      <humanTask id="review" name="Review"
                                 flowable:assignee="olivia"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key, key));
        deploy("cmmn", key);
        String caseId = startCmmn(key, "{\"variables\":{}}");
        assertThat(caseView(caseId).path("variables").has("doc")).isFalse();
        completeCaseTask(caseId, "review");
        // Enforcer plan item gated by the sentry upserted the variable
        // before the auto-complete case ended.
        assertThat(cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseId).singleResult()).isNull();
        var historicVariables = cmmnHistoryService
                .createHistoricVariableInstanceQuery()
                .caseInstanceId(caseId).list();
        assertThat(historicVariables.stream()
                .map(variable -> variable.getVariableName()).toList())
                .contains("doc", "__caseFile_doc_transition");
    }

    // --- helpers ---

    private String bpmnXml(String key, String processBody, String extraRoots) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                  xmlns:flowable="http://flowable.org/bpmn"
                                  id="Definitions_%s"
                                  targetNamespace="http://example.com/spike">
                  <bpmn:process id="%s" name="%s" isExecutable="true">
                %s
                  </bpmn:process>
                %s
                </bpmn:definitions>
                """.formatted(key, key, key, processBody, extraRoots);
    }

    private String cmmnXml(String key, String caseBody, String extraRoots) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             targetNamespace="http://example.com/spike">
                %s
                  <case id="%s" name="%s">
                %s
                  </case>
                </definitions>
                """.formatted(extraRoots, key, key, caseBody);
    }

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

    private void deploy(String type, String key) throws Exception {
        MvcResult result = mockMvc.perform(post(BASE + "/" + type + "/"
                        + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andReturn();
        assertThat(result.getResponse().getStatus())
                .as("deploy %s/%s: %s", type, key,
                        result.getResponse().getContentAsString())
                .isEqualTo(200);
        assertThat(read(result).path("key").asText()).isEqualTo(key);
    }

    private String startBpmn(String key, String variablesJson)
            throws Exception {
        String body = variablesJson.startsWith("{\"variables\"")
                ? variablesJson : "{\"variables\":" + variablesJson + "}";
        MvcResult result = mockMvc.perform(post(BASE + "/bpmn/" + key
                        + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        return read(result).path("processInstanceId").asText();
    }

    private String startCmmn(String key, String body) throws Exception {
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

    private String planItemState(JsonNode view, String definitionId) {
        for (JsonNode item : view.path("planItems")) {
            if (definitionId.equals(item.path("definitionId").asText())) {
                return item.path("state").asText();
            }
        }
        throw new AssertionError("No plan item " + definitionId + " in "
                + view.path("planItems"));
    }

    private String planItemInstanceId(JsonNode view, String definitionId) {
        for (JsonNode item : view.path("planItems")) {
            if (definitionId.equals(item.path("definitionId").asText())) {
                return item.path("id").asText();
            }
        }
        throw new AssertionError("No plan item " + definitionId);
    }

    /**
     * Move the instance's timer job to executable and let it run.
     * The async executor is always on and may execute the moved job
     * before (or concurrently with) the manual executeJob call:
     * JobNotFound / optimistic locking when it finished first, or
     * "UserTask should not be signalled before complete" when the
     * manual call loaded the job before the executor's transaction
     * committed and then signals the execution the executor already
     * advanced to the user task. All three are the same effect
     * exactly once -- but only if the job really left every queue,
     * which the poll below verifies (same rule as the Inspect
     * timer trigger); a job still queued after the deadline, or
     * parked in dead-letter, fails here and the caller's task
     * assertion still has to hold.
     */
    private void fireTimerJob(String processInstanceId)
            throws Exception {
        var timerJobs = managementService.createTimerJobQuery()
                .processInstanceId(processInstanceId).list();
        assertThat(timerJobs).hasSize(1);
        String jobId = timerJobs.get(0).getId();
        managementService.moveTimerToExecutableJob(jobId);
        try {
            managementService.executeJob(jobId);
        } catch (org.flowable.common.engine.api.FlowableException
                raced) {
            // Executor may have run it first/concurrently; the
            // queue poll below decides whether that is true.
            if (!String.valueOf(raced.getMessage()).contains(
                    "should not be signalled")
                    && !(raced instanceof org.flowable.job.api
                            .JobNotFoundException)
                    && !(raced instanceof org.flowable.common.engine
                            .api.FlowableOptimisticLockingException)) {
                throw raced;
            }
        }
        long deadline = System.currentTimeMillis() + 30000;
        while (queuedJobCount(jobId) > 0
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
        }
        assertThat(queuedJobCount(jobId)).isZero();
    }

    private long queuedJobCount(String jobId) {
        return managementService.createJobQuery().jobId(jobId).count()
                + managementService.createTimerJobQuery()
                        .jobId(jobId).count()
                + managementService.createDeadLetterJobQuery()
                        .jobId(jobId).count()
                + managementService.createSuspendedJobQuery()
                        .jobId(jobId).count();
    }

    private List<String> tasks(String processInstanceId) {
        return taskService.createTaskQuery()
                .processInstanceId(processInstanceId).list().stream()
                .map(task -> task.getTaskDefinitionKey()).toList();
    }

    private void completeTask(String processInstanceId, String definitionKey) {
        var tasks = taskService.createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey(definitionKey).list();
        assertThat(tasks).hasSize(1);
        taskService.complete(tasks.get(0).getId());
    }

    private void completeCaseTask(String caseId, String definitionId) {
        var tasks = cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseId).taskDefinitionKey(definitionId)
                .list();
        assertThat(tasks).hasSize(1);
        cmmnTaskService.complete(tasks.get(0).getId());
    }

    /** Execution subscribed to a message event. */
    private String messageExecution(String processInstanceId,
                                    String messageName) {
        return runtimeService.createEventSubscriptionQuery()
                .processInstanceId(processInstanceId)
                .eventType("message").eventName(messageName).list()
                .stream().findFirst()
                .orElseThrow(() -> new AssertionError(
                        "No message subscription " + messageName + " in "
                                + processInstanceId))
                .getExecutionId();
    }

    /** Execution waiting at an activity whose id starts with prefix. */
    private String executionAt(String processInstanceId, String prefix) {
        return runtimeService.createExecutionQuery()
                .processInstanceId(processInstanceId).list().stream()
                .filter(execution -> execution.getActivityId() != null
                        && execution.getActivityId().startsWith(prefix))
                .map(execution -> execution.getId())
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "No execution at " + prefix + " in "
                                + processInstanceId));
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

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString());
    }
}
