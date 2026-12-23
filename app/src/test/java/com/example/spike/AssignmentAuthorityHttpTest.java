package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.assignment.infrastructure.persistence.AssignmentAuditRepository;
import com.example.spike.identity.sync.CanonicalGroup;
import com.example.spike.identity.sync.CanonicalGroupRepository;
import com.example.spike.identity.sync.GroupMember;
import com.example.spike.identity.sync.GroupMemberRepository;
import com.example.spike.sla.application.SlaActionExecutor;
import com.example.spike.sla.application.SlaDefinitionValidator;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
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
 * AssignmentTarget resolver/API, virtual-group Work inbox/claim, authority
 * enforcement on BPMN/CMMN completion, modeling validate/deploy guard,
 * security-policy assignment targets and the SLA assignmentTarget entry.
 * Uses the seeded loan org (officer1 -> manager1 -> director1, limits
 * 100M/500M/5B, active delegate manager1 -> director1).
 */
@SpringBootTest
class AssignmentAuthorityHttpTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String WRITE = "access-modeling-write";
    private static final String MODELING = "/api/modeling/definitions";

    @Autowired private WebApplicationContext context;
    @Autowired private TaskService taskService;
    @Autowired private CanonicalGroupRepository canonicalGroups;
    @Autowired private GroupMemberRepository groupMembers;
    @Autowired private AssignmentAuditRepository auditRepository;
    @Autowired private SlaDefinitionValidator slaValidator;
    @Autowired private SlaActionExecutor slaActionExecutor;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void resolvePreviewValidateOptions() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String groupKey = "loan-reviewers-" + suffix;
        String roleKey = "approvers-" + suffix;
        seedCanonical(CanonicalGroup.KIND_GROUP, groupKey, "officer1");
        seedCanonical(CanonicalGroup.KIND_ROLE, roleKey, "manager1");

        // Personal: managerOf applies delegation (manager1 -> director1).
        JsonNode manager = resolve("{\"target\":{\"type\":\"managerOf\"},"
                + "\"context\":{\"initiator\":\"officer1\"}}", false);
        assertThat(manager.path("assignee").asText()).isEqualTo("director1");
        assertThat(manager.path("empty").asBoolean()).isFalse();
        assertThat(manager.path("auditId").isNull()).isFalse();

        // Preview never audits.
        JsonNode preview = resolve("{\"target\":{\"type\":\"managerOf\"},"
                + "\"context\":{\"initiator\":\"officer1\"}}", true);
        assertThat(preview.path("auditId").isNull()).isTrue();

        // Authority: 300M needs manager level, delegate lands on director.
        JsonNode authority = resolve("{\"target\":{\"type\":\"authority\","
                + "\"amount\":300000000},\"context\":{\"initiator\":\"officer1\"}}", true);
        assertThat(authority.path("assignee").asText()).isEqualTo("director1");

        // Authority above every limit is empty; fallback takes over.
        JsonNode fallback = resolve("{\"target\":{\"type\":\"authority\","
                + "\"amount\":6000000000,\"fallback\":{\"type\":\"user\","
                + "\"key\":\"director1\"}},\"context\":{\"initiator\":\"officer1\"}}",
                true);
        assertThat(fallback.path("assignee").asText()).isEqualTo("director1");
        assertThat(fallback.path("empty").asBoolean()).isFalse();
        assertThat(fallback.path("warnings").toString()).contains("exceeds every");

        // Queues stay dynamic candidate groups.
        JsonNode unit = resolve("{\"target\":{\"type\":\"orgUnit\",\"key\":\"credit\"}}",
                true);
        assertThat(unit.path("candidateGroups").get(0).asText())
                .isEqualTo("org:unit:credit");
        assertThat(unit.path("empty").asBoolean()).isFalse();
        JsonNode position = resolve(
                "{\"target\":{\"type\":\"position\",\"key\":\"manager\"}}", true);
        assertThat(position.path("candidateGroups").get(0).asText())
                .isEqualTo("org:position:manager");
        JsonNode group = resolve("{\"target\":{\"type\":\"group\",\"key\":\""
                + groupKey + "\"}}", true, "assignment-test");
        assertThat(group.path("candidateGroups").get(0).asText()).isEqualTo(groupKey);
        assertThat(group.path("empty").asBoolean()).isFalse();
        JsonNode role = resolve("{\"target\":{\"type\":\"role\",\"key\":\""
                + roleKey + "\"}}", true, "assignment-test");
        assertThat(role.path("candidateGroups").get(0).asText())
                .isEqualTo("role:" + roleKey);

        // Unknown group: empty, candidate group kept for later members.
        JsonNode unknown = resolve(
                "{\"target\":{\"type\":\"group\",\"key\":\"no-such-" + suffix + "\"}}",
                true);
        assertThat(unknown.path("empty").asBoolean()).isTrue();
        assertThat(unknown.path("candidateGroups").size()).isEqualTo(1);

        // Case role + safe expression; unsafe expression is empty.
        JsonNode caseRole = resolve("{\"target\":{\"type\":\"caseRole\","
                + "\"key\":\"reviewer\"},\"context\":{\"caseRoles\":"
                + "{\"reviewer\":\"" + groupKey + "\"}}}", true, "assignment-test");
        assertThat(caseRole.path("candidateGroups").get(0).asText()).isEqualTo(groupKey);
        JsonNode expression = resolve("{\"target\":{\"type\":\"expression\","
                + "\"expression\":\"${approver}\"},\"context\":{\"variables\":"
                + "{\"approver\":\"director1\"}}}", true);
        assertThat(expression.path("assignee").asText()).isEqualTo("director1");
        JsonNode unsafe = resolve("{\"target\":{\"type\":\"expression\","
                + "\"expression\":\"${approver.delete()}\"},\"context\":"
                + "{\"variables\":{\"approver\":\"director1\"}}}", true);
        assertThat(unsafe.path("empty").asBoolean()).isTrue();

        // Validate: unknown key errors, known queue passes.
        MvcResult validated = mockMvc.perform(post("/api/assignment/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targets\":[{\"type\":\"group\",\"key\":\"no-such-"
                                + suffix + "\"},{\"type\":\"orgUnit\",\"key\":\"credit\"},"
                                + "{\"type\":\"authority\"}]}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode validation = read(validated);
        assertThat(validation.path("valid").asBoolean()).isFalse();
        assertThat(validation.path("problems").size()).isEqualTo(2);

        // Options picker + tenant isolation + permission gate.
        mockMvc.perform(get("/api/assignment/options").param("type", "orgUnit")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.key=='credit')].memberCount")
                        .value(org.hamcrest.Matchers.hasItem(2)));
        mockMvc.perform(get("/api/assignment/options").param("type", "user")
                        .header(USER, "olivia").header(TENANT, "other-tenant")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mockMvc.perform(get("/api/assignment/options")
                        .header(USER, "officer1").header(TENANT, "default")
                        .header(GROUPS, "approvers"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ASSIGNMENT_FORBIDDEN"));
    }

    @Test
    void workInboxAndClaimExpandVirtualGroups() throws Exception {
        String key = "queueProcess" + System.nanoTime();
        saveModeling("bpmn", key, graphContent(),
                bpmnXml(key, "flowable:candidateGroups=\"org:position:manager\""));
        String processId = startBpmn(key, "{\"variables\":{}}");
        String taskId = taskService.createTaskQuery().processInstanceId(processId)
                .singleResult().getId();

        // Manager holds the position: task is mine and claimable.
        MvcResult mine = mockMvc.perform(get("/api/work/tasks").param("mine", "true")
                        .header(USER, "manager1").header(TENANT, "default")
                        .header(GROUPS, "access-forms"))
                .andExpect(status().isOk()).andReturn();
        assertThat(read(mine).path("items").toString()).contains(taskId);
        // Officer does not hold it.
        mockMvc.perform(post("/api/work/tasks/" + taskId + "/claim")
                        .header(USER, "officer1").header(TENANT, "default")
                        .header(GROUPS, "access-forms"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/work/tasks/" + taskId + "/claim")
                        .header(USER, "manager1").header(TENANT, "default")
                        .header(GROUPS, "access-forms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").value("manager1"));
    }

    @Test
    void authorityEnforceBpmnComplete() throws Exception {
        String key = "authorityProcess" + System.nanoTime();
        saveModeling("bpmn", key, graphContent(), bpmnXml(key, ""));
        String vars = "{\"variables\":{\"srAuthorityEnforce\":true,"
                + "\"amount\":300000000,\"initiator\":\"officer1\"}}";

        // Officer limit 100M < 300M: 403, task stays open, audit snapshot.
        String processId = startBpmn(key, vars);
        String taskId = onlyTask(processId);
        mockMvc.perform(complete(taskId, "officer1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("AUTHORITY_LIMIT_EXCEEDED"));
        assertThat(taskService.createTaskQuery().taskId(taskId).count()).isEqualTo(1);
        assertThat(auditRepository.findByTenantIdAndTaskIdOrderByIdDesc(
                "default", taskId)).isNotEmpty()
                .allSatisfy(row -> {
                    assertThat(row.getAmount()).isEqualByComparingTo("300000000");
                    assertThat(row.getInitiator()).isEqualTo("officer1");
                });
        // Manager limit 500M covers it, not the initiator: allowed.
        mockMvc.perform(complete(taskId, "manager1")).andExpect(status().isOk());

        // Segregation of duties: completer == initiator.
        String sodProcess = startBpmn(key, "{\"variables\":"
                + "{\"srAuthorityEnforce\":true,\"amount\":50000000,"
                + "\"initiator\":\"officer1\"}}");
        mockMvc.perform(complete(onlyTask(sodProcess), "officer1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("AUTHORITY_SEGREGATION_OF_DUTIES"));

        // SoD through delegation: director1 is manager1's approval delegate.
        String delegateProcess = startBpmn(key, "{\"variables\":"
                + "{\"srAuthorityEnforce\":true,\"amount\":50000000,"
                + "\"initiator\":\"manager1\"}}");
        mockMvc.perform(complete(onlyTask(delegateProcess), "director1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("AUTHORITY_SEGREGATION_OF_DUTIES"));

        // No flag: legacy behaviour, anyone completes.
        String plainProcess = startBpmn(key, "{\"variables\":{\"amount\":300000000}}");
        mockMvc.perform(complete(onlyTask(plainProcess), "officer1"))
                .andExpect(status().isOk());
    }

    @Test
    void authorityEnforceCmmnSrReferenceAndModelingGuard() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String caseKey = "authorityCase" + suffix;
        String content = """
                {"nodes":[{"id":"approve","type":"humanTask","props":{
                  "assignee":"director1",
                  "assignmentTarget":{"type":"position","key":"director"},
                  "authorityEnforce":true,
                  "authorityAmountVariable":"loanAmount"}}],
                 "edges":[],"sentries":[]}
                """;
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Defs" targetNamespace="http://example">
                  <cmmn:case id="%s" name="Authority">
                    <cmmn:casePlanModel id="plan" name="Authority" autoComplete="true">
                      <cmmn:planItem id="pi_approve" definitionRef="approve"/>
                      <cmmn:humanTask id="approve" name="Approve"
                          flowable:assignee="director1">
                        <cmmn:extensionElements>
                          <sr:reference authorityEnforce="true"
                              authorityAmountVariable="loanAmount"/>
                        </cmmn:extensionElements>
                      </cmmn:humanTask>
                    </cmmn:casePlanModel>
                  </cmmn:case>
                </cmmn:definitions>
                """.formatted(caseKey);
        saveModeling("cmmn", caseKey, content, xml);
        mockMvc.perform(post(MODELING + "/cmmn/" + caseKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isOk());
        MvcResult started = mockMvc.perform(post(MODELING + "/cmmn/" + caseKey + "/start")
                        .header(USER, "officer1").header(TENANT, "default")
                        .header(GROUPS, WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"loanAmount\":300000000,"
                                + "\"initiator\":\"officer1\"}}"))
                .andExpect(status().isOk()).andReturn();
        String caseId = read(started).path("caseInstanceId").asText();
        String taskId = taskService.createTaskQuery().scopeId(caseId)
                .singleResult().getId();
        mockMvc.perform(complete(taskId, "officer1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode")
                        .value("AUTHORITY_LIMIT_EXCEEDED"));
        mockMvc.perform(complete(taskId, "director1")).andExpect(status().isOk());

        // Modeling validate/deploy guard on unknown assignment keys.
        String badKey = "badTargetProcess" + suffix;
        String badContent = """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"review","type":"userTask","props":{
                    "assignmentTarget":{"type":"group","key":"no-such-group-%s"}}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"review"},
                          {"id":"f2","source":"review","target":"end"}]}
                """.formatted(suffix);
        saveModeling("bpmn", badKey, badContent, bpmnXml(badKey, ""));
        Map<String, Object> validateBody = new LinkedHashMap<>();
        validateBody.put("content", objectMapper.readTree(badContent));
        validateBody.put("xml", bpmnXml(badKey, ""));
        MvcResult validated = mockMvc.perform(post(MODELING + "/bpmn/" + badKey
                                + "/validate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "access-design")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validateBody)))
                .andExpect(status().isOk()).andReturn();
        assertThat(read(validated).path("valid").asBoolean()).isFalse();
        assertThat(read(validated).path("problems").toString())
                .contains("ASSIGNMENT_TARGET_INVALID");
        mockMvc.perform(post(MODELING + "/bpmn/" + badKey + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void securityPolicyAssignmentTargetAndSlaTarget() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String policyKey = "positionPolicy" + suffix;
        mockMvc.perform(post("/api/design/security-policies")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"" + policyKey + "\","
                                + "\"assignmentTargets\":[{\"type\":\"position\","
                                + "\"key\":\"manager\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignmentTargets[0].type").value("position"));

        String key = "policyTargetProcess" + suffix;
        String content = """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"review","type":"userTask",
                   "props":{"securityPolicyKey":"%s"}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"review"},
                          {"id":"f2","source":"review","target":"end"}]}
                """.formatted(policyKey);
        saveModeling("bpmn", key, content, bpmnXml(key, ""));
        // Officer does not hold the manager position: policy blocks start.
        mockMvc.perform(post(MODELING + "/bpmn/" + key + "/start")
                        .header(USER, "officer1").header(TENANT, "default")
                        .header(GROUPS, WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(MODELING + "/bpmn/" + key + "/start")
                        .header(USER, "manager1").header(TENANT, "default")
                        .header(GROUPS, WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk());

        // SLA validator accepts a known assignmentTarget, rejects unknown.
        String sla = """
                {"key":"slaTarget%s","name":"SLA","slaType":"completion",
                 "completionDueDateValue":4,"completionDueDateTimeUnit":"hours",
                 "escalationDefinitions":[{"stepId":"e1","escalationType":"relative",
                   "escalationRelativeType":"beforeDueDate",
                   "escalationTimeValue":1,"escalationTimeUnit":"hours",
                   "action":"assignment","actionConfig":{"assignmentPayload":[
                     {"selection":"assignmentTarget",
                      "assignmentTarget":{"type":"orgUnit","key":"%s"}}]}}]}
                """;
        assertThat(slaValidator.validate("default",
                objectMapper.readTree(sla.formatted(suffix, "credit"))))
                .noneMatch(p -> p.description().contains("assignmentTarget"));
        assertThat(slaValidator.validate("default",
                objectMapper.readTree(sla.formatted(suffix, "no-such-unit"))))
                .anyMatch(p -> p.description().contains("assignmentTarget"));

        // SLA executor applies the queue candidate group to the task.
        String processKey = "slaTargetProcess" + suffix;
        saveModeling("bpmn", processKey, graphContent(), bpmnXml(processKey, ""));
        String processId = startBpmn(processKey, "{\"variables\":{}}");
        String taskId = onlyTask(processId);
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId("default");
        instance.setTaskId(taskId);
        instance.setProcessInstanceId(processId);
        instance.setScopeType("task");
        instance.setScopeId(taskId);
        JsonNode actionConfig = objectMapper.readTree(
                "{\"assignmentPayload\":[{\"selection\":\"assignmentTarget\","
                        + "\"assignmentTarget\":{\"type\":\"position\","
                        + "\"key\":\"manager\"}}]}");
        boolean executed = slaActionExecutor.executeStep(instance,
                new SlaDefinition.Step("assignment", null, actionConfig),
                "ESCALATION", "system");
        assertThat(executed).isTrue();
        assertThat(taskService.getIdentityLinksForTask(taskId))
                .anySatisfy(link -> assertThat(link.getGroupId())
                        .isEqualTo("org:position:manager"));
    }

    // -------------------------------------------------------------- helpers

    private void seedCanonical(String kind, String key, String member) {
        CanonicalGroup group = new CanonicalGroup();
        group.setTenantId("assignment-test");
        group.setKind(kind);
        group.setGroupKey(key);
        group.setDisplayName(key);
        group.setSource("test");
        group.setActive(true);
        canonicalGroups.save(group);
        GroupMember row = new GroupMember();
        row.setTenantId("assignment-test");
        row.setKind(kind);
        row.setGroupKey(key);
        row.setUserId(member);
        row.setSource("test");
        groupMembers.save(row);
    }

    private JsonNode resolve(String body, boolean preview) throws Exception {
        return resolve(body, preview, "default");
    }

    private JsonNode resolve(String body, boolean preview, String tenant)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/assignment/"
                                + (preview ? "preview" : "resolve"))
                        .header(USER, "olivia").header(TENANT, tenant)
                        .header(GROUPS, WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk()).andReturn();
        return read(result);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
            complete(String taskId, String user) {
        return post("/api/modeling/tasks/" + taskId + "/complete")
                .header(USER, user).header(TENANT, "default")
                .header(GROUPS, WRITE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\":{}}");
    }

    private String graphContent() {
        return """
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"review","type":"userTask","props":{}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[{"id":"f1","source":"start","target":"review"},
                          {"id":"f2","source":"review","target":"end"}]}
                """;
    }

    private String bpmnXml(String key, String userTaskAttributes) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    id="Defs" targetNamespace="http://example">
                  <bpmn:process id="%s" isExecutable="true">
                    <bpmn:startEvent id="start"/>
                    <bpmn:userTask id="review" name="Review" %s/>
                    <bpmn:endEvent id="end"/>
                    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <bpmn:sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                  </bpmn:process>
                </bpmn:definitions>
                """.formatted(key, userTaskAttributes);
    }

    private void saveModeling(String type, String key, String content, String xml)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", objectMapper.readTree(content));
        body.put("xml", xml);
        mockMvc.perform(post(MODELING).header(USER, "olivia")
                        .header(TENANT, "default").header(GROUPS, WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    private String startBpmn(String key, String body) throws Exception {
        MvcResult result = mockMvc.perform(post(MODELING + "/bpmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, WRITE).contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk()).andReturn();
        return read(result).path("processInstanceId").asText();
    }

    private String onlyTask(String processId) {
        return taskService.createTaskQuery().processInstanceId(processId)
                .singleResult().getId();
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
