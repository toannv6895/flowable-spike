package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.notification.infrastructure.persistence.EmailQueueRepository;
import com.example.spike.org.application.OrgRoutingService;
import com.example.spike.sla.application.DbSlaTimerScheduler;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Org routing in the engines: the orgRouting expression bean in BPMN/CMMN
 * assignees, and SLA assignment/email org-rule targets with fallback audit.
 * Uses the seeded loan org (officer1 -&gt; manager1 -&gt; director1, active
 * delegate manager1 -&gt; director1).
 */
@SpringBootTest
class OrgRoutingEngineTest {

    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private OrgRoutingService orgRouting;
    @Autowired private SlaDefinitionService definitionService;
    @Autowired private DbSlaTimerScheduler timerScheduler;
    @Autowired private SlaInstanceRepository instanceRepository;
    @Autowired private SlaAuditRepository auditRepository;
    @Autowired private EmailQueueRepository emailQueueRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void orgRoutingBeanMethods() {
        assertThat(orgRouting.managerOf("officer1")).isEqualTo("director1");
        assertThat(orgRouting.positionHolder("director")).isEqualTo("director1");
        assertThat(orgRouting.authority(300_000_000L)).isEqualTo("director1");
        assertThat(orgRouting.authorityFor("50000000", "officer1")).isEqualTo("director1");
        assertThat(orgRouting.managerOf("ghost")).isNull();
        assertThat(orgRouting.managerChain("default", "officer1"))
                .containsExactly("manager1", "director1");
    }

    @Test
    void bpmnAssigneeExpressionsUseOrgRouting() {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="orgRoutingProcess" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="managerTask"/>
                    <userTask id="managerTask" name="Manager"
                              flowable:assignee="${orgRouting.managerOf(initiator)}"/>
                    <sequenceFlow id="f2" sourceRef="managerTask" targetRef="authorityTask"/>
                    <userTask id="authorityTask" name="Authority"
                              flowable:assignee="${orgRouting.authority(amount)}"/>
                    <sequenceFlow id="f3" sourceRef="authorityTask" targetRef="positionTask"/>
                    <userTask id="positionTask" name="Position"
                              flowable:assignee="${orgRouting.positionHolder('officer')}"/>
                    <sequenceFlow id="f4" sourceRef="positionTask" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """;
        repositoryService.createDeployment()
                .addString("org-routing.bpmn20.xml", bpmn).deploy();
        var process = runtimeService.startProcessInstanceByKey("orgRoutingProcess",
                Map.of("initiator", "officer1", "amount", 300_000_000L));

        Task managerTask = singleTask(process.getId());
        assertThat(managerTask.getTaskDefinitionKey()).isEqualTo("managerTask");
        assertThat(managerTask.getAssignee()).isEqualTo("director1");
        taskService.complete(managerTask.getId());

        Task authorityTask = singleTask(process.getId());
        assertThat(authorityTask.getTaskDefinitionKey()).isEqualTo("authorityTask");
        assertThat(authorityTask.getAssignee()).isEqualTo("director1");
        taskService.complete(authorityTask.getId());

        Task positionTask = singleTask(process.getId());
        assertThat(positionTask.getTaskDefinitionKey()).isEqualTo("positionTask");
        assertThat(positionTask.getAssignee()).isEqualTo("officer1");
        taskService.complete(positionTask.getId());
    }

    @Test
    void cmmnAssigneeExpressionUsesOrgRouting() {
        String cmmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             targetNamespace="http://example.com/spike">
                  <case id="orgRoutingCase" name="Org Routing Case">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="planItemReview" definitionRef="reviewTask"/>
                      <humanTask id="reviewTask" name="Review"
                                 flowable:assignee="${orgRouting.managerOf(initiator)}"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """;
        cmmnRepositoryService.createDeployment().addString("org-routing.cmmn", cmmn).deploy();
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey("orgRoutingCase")
                .variable("initiator", "officer1")
                .start();
        List<Task> tasks = cmmnTaskService.createTaskQuery()
                .caseInstanceId(caseInstance.getId()).list();
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).getAssignee()).isEqualTo("director1");
    }

    @Test
    void slaEscalationAssignmentAndEmailOrgTargets() throws Exception {
        definitionService.deploy("default", objectMapper.readTree("""
                {"key":"orgEscSla","name":"Org escalation","slaType":"completion",
                 "businessCalendarType":"24_7","completionDueDateValue":"2",
                 "completionDueDateTimeUnit":"second",
                 "initializationDefinitions":[{"action":"email","condition":"",
                   "actionConfig":{"emailPayload":{"to":["org:assigneeManager"],
                     "subject":"org-escalation-mail","body":"manager please review",
                     "bodyType":"text"}}}],
                 "assignmentDefinitions":[],
                 "escalationDefinitions":[{"stepId":"esc-org","escalationType":"completion",
                   "escalationRelativeType":"before","escalationTimeValue":"1",
                   "escalationTimeUnit":"second","action":"assignment","condition":"",
                   "actionConfig":{"assignmentPayload":[
                     {"type":"assignee","selection":"orgRule","rule":"assigneeManager"}]}}],
                 "completionDefinitions":[]}
                """), "olivia");
        Task task = startSlaTask("orgEscProcess", "orgEscSla", "officer1");

        // Email org target resolved at initialization to the delegate's email.
        assertThat(emailQueueRepository.findByTenantIdOrderByIdDesc("default"))
                .anyMatch(e -> "org-escalation-mail".equals(e.getSubject())
                        && e.getToAddresses().contains("director1@example.com"));

        timerScheduler.fireDueTimers(Instant.now().plusSeconds(60));
        Task after = taskService.createTaskQuery().taskId(task.getId()).singleResult();
        assertThat(after.getAssignee()).isEqualTo("director1");
        SlaInstanceEntity instance = instanceForTask(task.getId());
        assertThat(auditRepository.findBySlaInstanceIdOrderByIdAsc(instance.getId()))
                .anyMatch(e -> "ORG_ROUTING_DELEGATED".equals(e.getEventType())
                        && e.getDetail().contains("assigneeManager"));
    }

    @Test
    void slaOrgTargetFallbackValueAndAudit() throws Exception {
        definitionService.deploy("default", objectMapper.readTree("""
                {"key":"orgFallbackSla","name":"Org fallback","slaType":"completion",
                 "businessCalendarType":"24_7","completionDueDateValue":"4",
                 "completionDueDateTimeUnit":"hour",
                 "initializationDefinitions":[{"action":"assignment","condition":"",
                   "actionConfig":{"assignmentPayload":[
                     {"type":"assignee","targetType":"org","rule":"position",
                      "positionCode":"no-such-position","fallbackValue":"fallbackUser"}]}}],
                 "assignmentDefinitions":[],"escalationDefinitions":[],
                 "completionDefinitions":[]}
                """), "olivia");
        Task task = startSlaTask("orgFallbackProcess", "orgFallbackSla", "officer1");
        Task after = taskService.createTaskQuery().taskId(task.getId()).singleResult();
        assertThat(after.getAssignee()).isEqualTo("fallbackUser");
        SlaInstanceEntity instance = instanceForTask(task.getId());
        assertThat(auditRepository.findBySlaInstanceIdOrderByIdAsc(instance.getId()))
                .anyMatch(e -> "ORG_ROUTING_FALLBACK".equals(e.getEventType())
                        && e.getDetail().contains("fallbackValue=fallbackUser"));
    }

    @Test
    void slaValidatorRejectsUnknownOrgRule() throws Exception {
        var content = objectMapper.readTree("""
                {"key":"orgBadSla","name":"Bad org","slaType":"completion",
                 "businessCalendarType":"24_7","completionDueDateValue":"4",
                 "completionDueDateTimeUnit":"hour",
                 "initializationDefinitions":[{"action":"assignment","condition":"",
                   "actionConfig":{"assignmentPayload":[
                     {"type":"assignee","selection":"orgRule","rule":"bogus"}]}}],
                 "assignmentDefinitions":[],"escalationDefinitions":[],
                 "completionDefinitions":[]}
                """);
        assertThatThrownBy(() -> definitionService.deploy("default", content, "olivia"))
                .isInstanceOf(SlaException.class);
    }

    private Task singleTask(String processInstanceId) {
        return taskService.createTaskQuery().processInstanceId(processInstanceId).singleResult();
    }

    private Task startSlaTask(String processId, String slaKey, String assignee) {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="%s">
                      <extensionElements><sla:reference key="%s"/></extensionElements>
                    </userTask>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processId, assignee, slaKey);
        repositoryService.createDeployment()
                .addString(processId + ".bpmn20.xml", bpmn).deploy();
        runtimeService.startProcessInstanceByKey(processId);
        return taskService.createTaskQuery().processDefinitionKey(processId)
                .orderByTaskCreateTime().desc().list().get(0);
    }

    private SlaInstanceEntity instanceForTask(String taskId) {
        return instanceRepository.findFirstByTaskIdOrderByIdDesc(taskId).orElseThrow();
    }
}
