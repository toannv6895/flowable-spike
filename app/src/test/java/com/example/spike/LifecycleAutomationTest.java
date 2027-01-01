package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.RuntimeService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Lifecycle P2/P3 backend: notification email queue (SMTP disabled rests
 * QUEUED), lifecycleAutomationTask presets through a real CMMN
 * deploy/start, single-use approval links, case initiator, and a blocking
 * case task waiting for its child case with in/out mapping.
 */
@SpringBootTest
class LifecycleAutomationTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String MODELING = "/api/modeling/definitions";
    private static final String NOTIFICATIONS = "/api/notifications";

    @Autowired private WebApplicationContext context;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private CmmnHistoryService cmmnHistoryService;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private RuntimeService runtimeService;
    @Autowired private com.example.spike.notification.infrastructure
            .persistence.EmailQueueRepository emailQueueRepository;
    @Autowired private com.example.spike.notification.application
            .NotificationTemplateRenderer templateRenderer;
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(org.springframework.test.web.servlet.request
                        .MockMvcRequestBuilders.get("/")
                        .header("X-Groups", "access-modeling-write,access-design,access-hub,access-forms"))
                .build();
    }

    @Test
    void emailQueueRendersTemplateAndRestsQueuedWithoutSmtp() throws Exception {
        String marker = "queue" + System.nanoTime();
        mockMvc.perform(post(NOTIFICATIONS + "/emails/test")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"reviewer@example.com\","
                                + "\"subject\":\"Case ${name} " + marker + "\","
                                + "\"body\":\"Hello ${name}, amount ${amount}\","
                                + "\"variables\":{\"name\":\"Loan A\","
                                + "\"amount\":500}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.subject")
                        .value("Case Loan A " + marker))
                .andExpect(jsonPath("$.body")
                        .value("Hello Loan A, amount 500"))
                .andExpect(jsonPath("$.source").value("api-test"));

        String list = mockMvc.perform(get(NOTIFICATIONS + "/emails")
                        .header(USER, "olivia").header(TENANT, "default")
                        .param("status", "QUEUED"))
                .andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(list).contains(marker);

        // Tenant isolation: another tenant does not see the row.
        String otherList = mockMvc.perform(get(NOTIFICATIONS + "/emails")
                        .header(USER, "other-tenant-user")
                        .header(TENANT, "other"))
                .andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(otherList).doesNotContain(marker);

        mockMvc.perform(post(NOTIFICATIONS + "/emails/test")
                        .header(USER, "olivia").header(TENANT, "default")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"\",\"subject\":\"x\",\"body\":\"y\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void automationPresetsRunThroughRealCmmnDeployStart() throws Exception {
        String key = "lifecycleAuto" + System.nanoTime();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:sr="http://orchestrate.example/sr"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Lifecycle Automation">
                    <casePlanModel id="plan" name="Plan" autoComplete="false">
                      <planItem id="pi_update" definitionRef="updateVars"/>
                      <planItem id="pi_email" definitionRef="sendMail">
                        <entryCriterion id="ec_email" sentryRef="sentry_update"/>
                      </planItem>
                      <planItem id="pi_hold" definitionRef="hold"/>
                      <planItem id="pi_doc" definitionRef="genDoc">
                        <entryCriterion id="ec_doc" sentryRef="sentry_email"/>
                      </planItem>
                      <sentry id="sentry_update">
                        <planItemOnPart id="on_update" sourceRef="pi_update">
                          <standardEvent>complete</standardEvent>
                        </planItemOnPart>
                      </sentry>
                      <sentry id="sentry_email">
                        <planItemOnPart id="on_email" sourceRef="pi_email">
                          <standardEvent>complete</standardEvent>
                        </planItemOnPart>
                      </sentry>
                      <task id="updateVars" name="Update" flowable:type="java"
                            flowable:delegateExpression="${lifecycleAutomationTask}">
                        <extensionElements>
                          <sr:reference automationKind="updateVariables"
                            updateVariables="status=reviewed; copiedAmount=${amount}; greeting=Hello ${customerName}; flagged=true"/>
                        </extensionElements>
                      </task>
                      <task id="sendMail" name="Mail" flowable:type="java"
                            flowable:delegateExpression="${lifecycleAutomationTask}">
                        <extensionElements>
                          <sr:reference automationKind="email"
                            emailTo="${customerEmail}"
                            emailSubject="Case ${customerName} ${status}"
                            emailBody="Greeting: ${greeting}"/>
                        </extensionElements>
                      </task>
                      <humanTask id="hold" name="Hold"
                                 flowable:assignee="olivia"/>
                      <task id="genDoc" name="Doc" flowable:type="java"
                            flowable:delegateExpression="${lifecycleAutomationTask}">
                        <extensionElements>
                          <sr:reference automationKind="generateDocument"
                            documentTemplate="Document for ${customerName}: ${status}"
                            documentName="${customerName}.txt"/>
                        </extensionElements>
                      </task>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key);
        // Diagram derived from the XML, as import does: an empty
        // editor graph over full XML is a mismatch and deploy blocks.
        saveCmmn(key, "{\"nodes\":["
                + "{\"id\":\"updateVars\",\"type\":\"serviceTask\",\"props\":{}},"
                + "{\"id\":\"sendMail\",\"type\":\"serviceTask\",\"props\":{}},"
                + "{\"id\":\"hold\",\"type\":\"humanTask\","
                + "\"props\":{\"assignee\":\"olivia\"}},"
                + "{\"id\":\"genDoc\",\"type\":\"serviceTask\",\"props\":{}}],"
                + "\"edges\":[{\"id\":\"sentry_update\",\"kind\":\"entry\","
                + "\"source\":\"updateVars\",\"target\":\"sendMail\"},"
                + "{\"id\":\"sentry_email\",\"kind\":\"entry\","
                + "\"source\":\"sendMail\",\"target\":\"genDoc\"}],"
                + "\"sentries\":[],"
                + "\"caseProps\":{\"initiator\":\"caseOwner\"}}", xml);
        String caseInstanceId = deployAndStart(key,
                "{\"customerName\":\"Loan A\","
                        + "\"customerEmail\":\"customer@example.com\","
                        + "\"amount\":500}");

        Map<String, Object> variables =
                cmmnRuntimeService.getVariables(caseInstanceId);
        assertThat(variables)
                .containsEntry("status", "reviewed")
                .containsEntry("greeting", "Hello Loan A")
                .containsEntry("flagged", true)
                .containsEntry("emailStatus", "QUEUED")
                .containsEntry("documentName", "Loan A.txt")
                // Case start initiator: caller identity, both variable names.
                .containsEntry("initiator", "olivia")
                .containsEntry("caseOwner", "olivia");
        assertThat(variables.get("emailQueueId")).isNotNull();
        // DOC-09: legacy inline template now stores a real content item;
        // the output variable holds its reference (+ rendered text).
        @SuppressWarnings("unchecked")
        Map<String, Object> generated =
                (Map<String, Object>) variables.get("generatedDocument");
        assertThat(generated).isNotNull();
        assertThat(generated.get("text"))
                .isEqualTo("Document for Loan A: reviewed");
        assertThat(generated.get("id")).isNotNull();
        assertThat(variables.get("generatedDocumentId"))
                .isEqualTo(generated.get("id"));
        assertThat(String.valueOf(variables.get("copiedAmount")))
                .isEqualTo("500");

        String emails = mockMvc.perform(get(NOTIFICATIONS + "/emails")
                        .header(USER, "olivia").header(TENANT, "default")
                        .param("caseInstanceId", caseInstanceId))
                .andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(emails).contains("customer@example.com")
                .contains("Case Loan A reviewed")
                .contains("lifecycleAutomationTask");
    }

    @Test
    void searchDuplicateFindsSameDefinitionTenantAndKeyValues()
            throws Exception {
        String key = "lifecycleDup" + System.nanoTime();
        String taxId = "TAX-" + System.nanoTime();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:sr="http://orchestrate.example/sr"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Duplicate Check">
                    <casePlanModel id="plan" name="Plan" autoComplete="false">
                      <planItem id="pi_dup" definitionRef="dupCheck"/>
                      <planItem id="pi_review" definitionRef="review"/>
                      <task id="dupCheck" name="Dup" flowable:type="java"
                            flowable:delegateExpression="${lifecycleAutomationTask}">
                        <extensionElements>
                          <sr:reference automationKind="searchDuplicate"
                            duplicateKeyFields="taxId"/>
                        </extensionElements>
                      </task>
                      <humanTask id="review" name="Review"
                                 flowable:assignee="olivia"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key);
        saveCmmn(key, "{\"nodes\":["
                + "{\"id\":\"dupCheck\",\"type\":\"serviceTask\",\"props\":{}},"
                + "{\"id\":\"review\",\"type\":\"humanTask\","
                + "\"props\":{\"assignee\":\"olivia\"}}],"
                + "\"edges\":[],\"sentries\":[]}", xml);

        String first = deployAndStart(key, "{\"taxId\":\"" + taxId + "\"}");
        assertThat(cmmnRuntimeService.getVariables(first))
                .containsEntry("duplicateFound", false)
                .containsEntry("duplicateCount", 0);

        String second = start(key, "{\"taxId\":\"" + taxId + "\"}");
        Map<String, Object> variables =
                cmmnRuntimeService.getVariables(second);
        assertThat(variables).containsEntry("duplicateFound", true)
                .containsEntry("duplicateCount", 1);
        assertThat(String.valueOf(variables.get("duplicateIds")))
                .contains(first);
    }

    @Test
    void approvalLinkIsSingleUseAndExpires() throws Exception {
        String key = "lifecycleApprove" + System.nanoTime();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Approval">
                    <casePlanModel id="plan" name="Plan" autoComplete="false">
                      <planItem id="pi_approve" definitionRef="approve"/>
                      <planItem id="pi_hold" definitionRef="hold"/>
                      <humanTask id="hold" name="Hold"
                                 flowable:assignee="olivia"/>
                      <humanTask id="approve" name="Approve loan"
                                 flowable:assignee="olivia"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(key);
        saveCmmn(key, "{\"nodes\":["
                + "{\"id\":\"approve\",\"type\":\"humanTask\","
                + "\"props\":{\"assignee\":\"olivia\"}},"
                + "{\"id\":\"hold\",\"type\":\"humanTask\","
                + "\"props\":{\"assignee\":\"olivia\"}}],"
                + "\"edges\":[],\"sentries\":[]}", xml);
        String caseInstanceId = deployAndStart(key, "{}");
        Task task = cmmnTaskService.createTaskQuery()
                .scopeId(caseInstanceId).taskDefinitionKey("approve")
                .singleResult();
        assertThat(task).isNotNull();

        // Another tenant cannot mint a link for this task.
        mockMvc.perform(post(NOTIFICATIONS + "/approval-links")
                        .header(USER, "other-tenant-user")
                        .header(TENANT, "other")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"" + task.getId()
                                + "\",\"ttlMinutes\":60}"))
                .andExpect(status().isNotFound());

        MvcResult created = mockMvc.perform(
                        post(NOTIFICATIONS + "/approval-links")
                                .header(USER, "olivia")
                                .header(TENANT, "default")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"taskId\":\"" + task.getId()
                                        + "\",\"ttlMinutes\":60}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.url").isNotEmpty())
                .andReturn();
        String token = objectMapper.readTree(
                created.getResponse().getContentAsString())
                .get("token").asString();

        // Public status, no identity headers, no task data leaked.
        String statusBody = mockMvc.perform(
                        get(NOTIFICATIONS + "/approval-links/" + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        assertThat(statusBody).doesNotContain(task.getId())
                .doesNotContain(caseInstanceId);

        mockMvc.perform(post(NOTIFICATIONS + "/approval-links/" + token
                        + "/action")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"maybe\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post(NOTIFICATIONS + "/approval-links/" + token
                        + "/action")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"approve\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("approve"));
        assertThat(cmmnTaskService.createTaskQuery().taskId(task.getId())
                .singleResult()).isNull();
        assertThat(cmmnRuntimeService.getVariables(caseInstanceId))
                .containsEntry("outcome", "approve")
                .containsEntry("approved", true);

        // Single use: second action and status say used / 410.
        mockMvc.perform(post(NOTIFICATIONS + "/approval-links/" + token
                        + "/action")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"reject\"}"))
                .andExpect(status().isGone());
        mockMvc.perform(get(NOTIFICATIONS + "/approval-links/" + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("USED"));
        mockMvc.perform(get(NOTIFICATIONS + "/approval-links/nope"))
                .andExpect(status().isNotFound());

        // Expired link: mint one, age it in the table, action is 410.
        String secondCase = start(key, "{}");
        Task secondTask = cmmnTaskService.createTaskQuery()
                .scopeId(secondCase).taskDefinitionKey("approve")
                .singleResult();
        MvcResult secondCreated = mockMvc.perform(
                        post(NOTIFICATIONS + "/approval-links")
                                .header(USER, "olivia")
                                .header(TENANT, "default")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"taskId\":\"" + secondTask.getId()
                                        + "\",\"ttlMinutes\":60}"))
                .andExpect(status().isOk()).andReturn();
        String secondToken = objectMapper.readTree(
                secondCreated.getResponse().getContentAsString())
                .get("token").asString();
        jdbcTemplate.update("update notification_approval_link "
                + "set expires_at = timestampadd(hour, -1, current_timestamp) "
                + "where task_id = ?", secondTask.getId());
        mockMvc.perform(get(NOTIFICATIONS + "/approval-links/" + secondToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXPIRED"));
        mockMvc.perform(post(NOTIFICATIONS + "/approval-links/" + secondToken
                        + "/action")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"approve\"}"))
                .andExpect(status().isGone());
        assertThat(cmmnTaskService.createTaskQuery()
                .taskId(secondTask.getId()).singleResult()).isNotNull();
    }

    @Test
    void blockingCaseTaskWaitsForChildAndMapsDataBack() throws Exception {
        String childKey = "lifecycleChild" + System.nanoTime();
        String parentKey = "lifecycleParent" + System.nanoTime();
        String childXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Child">
                    <casePlanModel id="plan" name="Plan" autoComplete="true">
                      <planItem id="pi_work" definitionRef="work"/>
                      <humanTask id="work" name="Child work"
                                 flowable:assignee="olivia"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(childKey);
        saveCmmn(childKey, "{\"nodes\":[{\"id\":\"work\","
                + "\"type\":\"humanTask\","
                + "\"props\":{\"assignee\":\"olivia\"}}],"
                + "\"edges\":[],\"sentries\":[]}",
                childXml);
        deploy(childKey);

        String parentXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:sr="http://orchestrate.example/sr"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Parent">
                    <casePlanModel id="plan" name="Plan" autoComplete="false">
                      <planItem id="pi_child" definitionRef="childTask"/>
                      <planItem id="pi_hold" definitionRef="hold"/>
                      <humanTask id="hold" name="Hold"
                                 flowable:assignee="olivia"/>
                      <caseTask id="childTask" name="Wait child"
                                isBlocking="true" caseRef="%s">
                        <extensionElements>
                          <sr:reference waitForChild="true"
                            mappingIn="parentAmount=childAmount"
                            mappingOut="childResult=parentResult"/>
                          <flowable:in source="parentAmount"
                                       target="childAmount"/>
                          <flowable:out source="childResult"
                                        target="parentResult"/>
                        </extensionElements>
                      </caseTask>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(parentKey, childKey);
        saveCmmn(parentKey, "{\"nodes\":["
                + "{\"id\":\"childTask\",\"type\":\"caseTask\","
                + "\"props\":{\"caseRef\":\"" + childKey + "\"}},"
                + "{\"id\":\"hold\",\"type\":\"humanTask\","
                + "\"props\":{\"assignee\":\"olivia\"}}],"
                + "\"edges\":[],\"sentries\":[]}",
                parentXml);
        String parentId = deployAndStart(parentKey,
                "{\"parentAmount\":500}");

        // Child started with mapped-in data; parent waits (no result yet).
        CaseInstance child = cmmnRuntimeService.createCaseInstanceQuery()
                .caseDefinitionKey(childKey)
                .variableValueEquals("childAmount", 500)
                .singleResult();
        assertThat(child).isNotNull();
        assertThat(cmmnRuntimeService.getVariables(parentId))
                .doesNotContainKey("parentResult");
        assertThat(cmmnRuntimeService.createPlanItemInstanceQuery()
                .caseInstanceId(parentId).planItemDefinitionId("childTask")
                .singleResult().getState()).isEqualTo("active");

        Task childTask = cmmnTaskService.createTaskQuery()
                .scopeId(child.getId()).singleResult();
        cmmnTaskService.complete(childTask.getId(),
                Map.of("childResult", "child-approved"));

        // Child completed -> mappingOut propagated, parent item completed.
        assertThat(cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(child.getId()).singleResult()).isNull();
        assertThat(cmmnRuntimeService.getVariables(parentId))
                .containsEntry("parentResult", "child-approved");
        // Completed plan items leave the runtime query; history keeps them.
        assertThat(cmmnHistoryService.createHistoricPlanItemInstanceQuery()
                .planItemInstanceCaseInstanceId(parentId)
                .planItemInstanceDefinitionId("childTask")
                .singleResult().getState()).isEqualTo("completed");
    }

    @Test
    void automationDelegateAlsoRunsInBpmn() throws Exception {
        String key = "lifecycleBpmn" + System.nanoTime();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sr="http://orchestrate.example/sr"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" name="Lifecycle BPMN" isExecutable="true">
                    <startEvent id="start"/>
                    <serviceTask id="update" name="Update"
                        flowable:delegateExpression="${lifecycleAutomationTask}">
                      <extensionElements>
                        <sr:reference automationKind="updateVariables"
                          updateVariables="status=bpmn-reviewed"/>
                      </extensionElements>
                    </serviceTask>
                    <userTask id="hold" name="Hold" flowable:assignee="olivia"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="update"/>
                    <sequenceFlow id="f2" sourceRef="update" targetRef="hold"/>
                    <sequenceFlow id="f3" sourceRef="hold" targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(key);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "bpmn");
        body.put("key", key);
        body.put("name", key);
        body.put("content", objectMapper.readTree(
                "{\"nodes\":[],\"edges\":[]}"));
        body.put("xml", xml);
        mockMvc.perform(post(MODELING).header(USER, "olivia")
                        .header(TENANT, "default").header(GROUPS, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
        mockMvc.perform(post(MODELING + "/bpmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin"))
                .andExpect(status().isOk());
        MvcResult started = mockMvc.perform(
                        post(MODELING + "/bpmn/" + key + "/start")
                                .header(USER, "olivia")
                                .header(TENANT, "default")
                                .header(GROUPS, "admin")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"variables\":{}}"))
                .andExpect(status().isOk()).andReturn();
        String processInstanceId = objectMapper.readTree(
                started.getResponse().getContentAsString())
                .get("processInstanceId").asString();
        assertThat(runtimeService.getVariables(processInstanceId))
                .containsEntry("status", "bpmn-reviewed");
    }

    @Test
    void emailSenderOutcomeMapsToQueueStatus() {
        // The queue sends through the one platform EmailSender
        // (spike.notification.mail.* + secret://); its outcome decides the
        // row status: SENT / FAILED with detail / QUEUED when SMTP is off.
        var sender = org.mockito.Mockito.mock(
                com.example.spike.notification.application.EmailSender.class);
        var service = new com.example.spike.notification.application
                .NotificationService(emailQueueRepository, templateRenderer,
                        sender);
        org.mockito.Mockito.when(sender.send(org.mockito.ArgumentMatchers
                        .any(com.example.spike.notification.domain
                                .EmailMessage.class)))
                .thenReturn(com.example.spike.notification.domain
                        .EmailSendResult.sent());
        var sent = service.enqueue("default", "a@example.com",
                "Hi ${name}", "Body", Map.of("name", "A"),
                "api-test", null, null);
        assertThat(sent.getStatus()).isEqualTo("SENT");
        assertThat(sent.getSentAt()).isNotNull();
        assertThat(sent.getSubject()).isEqualTo("Hi A");

        org.mockito.Mockito.when(sender.send(org.mockito.ArgumentMatchers
                        .any(com.example.spike.notification.domain
                                .EmailMessage.class)))
                .thenReturn(com.example.spike.notification.domain
                        .EmailSendResult.failed("smtp down"));
        var failed = service.enqueue("default", "a@example.com",
                "Hi", "Body", Map.of(), "api-test", null, null);
        assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(failed.getError()).contains("smtp down");

        org.mockito.Mockito.when(sender.send(org.mockito.ArgumentMatchers
                        .any(com.example.spike.notification.domain
                                .EmailMessage.class)))
                .thenReturn(com.example.spike.notification.domain
                        .EmailSendResult.queued(
                                "smtp not configured "
                                        + "(spike.notification.mail"
                                        + ".enabled=false)"));
        var queued = service.enqueue("default", "a@example.com",
                "Hi", "Body", Map.of(), "api-test", null, null);
        assertThat(queued.getStatus()).isEqualTo("QUEUED");
        assertThat(queued.getError()).isNull();
    }

    private void saveCmmn(String key, String content, String xml)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "cmmn");
        body.put("key", key);
        body.put("name", key);
        body.put("content", objectMapper.readTree(content));
        body.put("xml", xml);
        mockMvc.perform(post(MODELING).header(USER, "olivia")
                        .header(TENANT, "default").header(GROUPS, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    private void deploy(String key) throws Exception {
        mockMvc.perform(post(MODELING + "/cmmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin"))
                .andExpect(status().isOk());
    }

    private String deployAndStart(String key, String variables)
            throws Exception {
        deploy(key);
        return start(key, variables);
    }

    private String start(String key, String variables) throws Exception {
        MvcResult result = mockMvc.perform(
                        post(MODELING + "/cmmn/" + key + "/start")
                                .header(USER, "olivia")
                                .header(TENANT, "default")
                                .header(GROUPS, "admin")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"variables\":" + variables + "}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode node = objectMapper.readTree(
                result.getResponse().getContentAsString());
        return node.get("caseInstanceId").asString();
    }
}
