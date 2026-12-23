package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.sla.application.DbSlaTimerScheduler;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.InstanceStates;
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

/** SLA runtime tests: BPMN/CMMN task, case/process scope, escalation, suspend. */
@SpringBootTest
class SlaRuntimeTest {

    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private SlaDefinitionService definitionService;
    @Autowired private SlaRuntimeService slaRuntimeService;
    @Autowired private DbSlaTimerScheduler timerScheduler;
    @Autowired private SlaInstanceRepository instanceRepository;
    @Autowired private SlaAuditRepository auditRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private void deployDefinition(String json) throws Exception {
        definitionService.deploy("default", objectMapper.readTree(json), "olivia");
    }

    private String bpmn(String processId, String slaKey, String processSlaKey) {
        String processExtension = processSlaKey == null ? "" : """
                <extensionElements><sla:reference key="%s"/></extensionElements>
                """.formatted(processSlaKey);
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    %s
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia">
                      <extensionElements><sla:reference key="%s"/></extensionElements>
                    </userTask>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processId, processExtension, slaKey);
    }

    private Task startBpmnTask(String processId, String slaKey) {
        repositoryService.createDeployment()
                .addString(processId + ".bpmn20.xml", bpmn(processId, slaKey, null)).deploy();
        runtimeService.startProcessInstanceByKey(processId);
        return taskService.createTaskQuery().processDefinitionKey(processId).singleResult();
    }

    private SlaInstanceEntity instanceForTask(String taskId) {
        return instanceRepository.findFirstByTaskIdOrderByIdDesc(taskId).orElseThrow();
    }

    @Test
    void bpmnTaskDueDateIsCreatePlusFourHoursForSampleSla() {
        Task task = startBpmnTask("slaLoanProcess", "loanApplicationSLA");
        assertThat(task).isNotNull();
        assertThat(task.getDueDate()).isNotNull();
        long diffSeconds = (task.getDueDate().getTime() - task.getCreateTime().getTime()) / 1000;
        assertThat(diffSeconds).isBetween(4 * 3600L - 5, 4 * 3600L + 5);
        SlaInstanceEntity instance = instanceForTask(task.getId());
        assertThat(instance.getCompletionDue()).isEqualTo(task.getDueDate().toInstant());
        assertThat(instance.getState()).isEqualTo(InstanceStates.ACTIVE);
    }

    @Test
    void reactionAndStartProgressCancelsReactionBreach() throws Exception {
        deployDefinition("""
                {"key":"slaReaction","name":"Reaction","slaType":"all","businessCalendarType":"24_7",
                 "completionDueDateValue":"4","completionDueDateTimeUnit":"hour",
                 "inProgressStartDueDateValue":"1","inProgressStartDueDateTimeUnit":"hour",
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[],"completionDefinitions":[]}
                """);
        Task task = startBpmnTask("slaReactionProcess", "slaReaction");
        SlaInstanceEntity instance = instanceForTask(task.getId());
        assertThat(instance.getReactionDue()).isNotNull();
        slaRuntimeService.startProgress(instance.getId(), "default", "olivia");
        timerScheduler.fireDueTimers(Instant.now().plusSeconds(2 * 3600));
        SlaInstanceEntity after = instanceRepository.findById(instance.getId()).orElseThrow();
        assertThat(after.getReactionActual()).isNotNull();
        assertThat(after.isReactionBreached()).isFalse();
    }

    @Test
    void escalationTimerAppliesPriorityAndBreachMarks() throws Exception {
        deployDefinition("""
                {"key":"slaEscalate","name":"Escalate","slaType":"completion","businessCalendarType":"24_7",
                 "completionDueDateValue":"2","completionDueDateTimeUnit":"second",
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[{"stepId":"esc-1","escalationType":"completion",
                   "escalationRelativeType":"before","escalationTimeValue":"1",
                   "escalationTimeUnit":"second","action":"priority","condition":"",
                   "actionConfig":{"priorityPayload":{"value":90}}}],
                 "completionDefinitions":[]}
                """);
        Task task = startBpmnTask("slaEscalateProcess", "slaEscalate");
        timerScheduler.fireDueTimers(Instant.now().plusSeconds(60));
        Task after = taskService.createTaskQuery().taskId(task.getId()).singleResult();
        assertThat(after.getPriority()).isEqualTo(90);
        SlaInstanceEntity instance = instanceForTask(task.getId());
        assertThat(instance.isCompletionBreached()).isTrue();
        assertThat(auditRepository.findBySlaInstanceIdOrderByIdAsc(instance.getId()))
                .anyMatch(e -> "ESCALATION_STEP".equals(e.getEventType()));
    }

    @Test
    void initializationAndCompletionStepsRun() throws Exception {
        deployDefinition("""
                {"key":"slaSteps","name":"Steps","slaType":"completion","businessCalendarType":"24_7",
                 "completionDueDateValue":"4","completionDueDateTimeUnit":"hour",
                 "initializationDefinitions":[{"action":"variable","condition":"",
                   "actionConfig":{"variablePayload":{"name":"slaInit","valueExpression":"${'yes'}"}}}],
                 "assignmentDefinitions":[],
                 "escalationDefinitions":[],
                 "completionDefinitions":[{"action":"sendconversationmessage","condition":"",
                   "actionConfig":{"sendconversationmessage":{"conversationId":"c1","messageText":"done"}}}]}
                """);
        Task task = startBpmnTask("slaStepsProcess", "slaSteps");
        assertThat(runtimeService.getVariable(task.getProcessInstanceId(), "slaInit")).isEqualTo("yes");
        taskService.complete(task.getId());
        // SLA completion runs on the after-commit executor
        // (prod-blocker 2026-12-23), so poll briefly for it.
        SlaInstanceEntity instance = instanceForTask(task.getId());
        long deadline = System.currentTimeMillis() + 5000;
        while (!InstanceStates.COMPLETED.equals(instance.getState())
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
            instance = instanceForTask(task.getId());
        }
        assertThat(instance.getState()).isEqualTo(InstanceStates.COMPLETED);
        assertThat(auditRepository.findBySlaInstanceIdOrderByIdAsc(instance.getId()))
                .anyMatch(e -> "SKIPPED_NOT_IMPLEMENTED".equals(e.getEventType()));
    }

    @Test
    void suspendAndResumeShiftsDueAndAutoResumeLimit() throws Exception {
        deployDefinition("""
                {"key":"slaSuspend","name":"Suspend","slaType":"completion","businessCalendarType":"24_7",
                 "completionDueDateValue":"1","completionDueDateTimeUnit":"hour",
                 "suspendAllowed":true,"suspendAllowedRoles":["assignee"],
                 "suspendTimeLimitConfig":{"type":"relatedToCompletion","value":"2","unit":"second"},
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[],"completionDefinitions":[]}
                """);
        Task task = startBpmnTask("slaSuspendProcess", "slaSuspend");
        SlaInstanceEntity instance = instanceForTask(task.getId());
        Date originalDue = task.getDueDate();

        slaRuntimeService.suspend(instance.getId(), "default", "olivia", Set.of(), "waiting");
        SlaInstanceEntity suspended = instanceRepository.findById(instance.getId()).orElseThrow();
        assertThat(suspended.getState()).isEqualTo(InstanceStates.SUSPENDED);

        timerScheduler.fireDueTimers(Instant.now().plusSeconds(10));
        SlaInstanceEntity resumed = instanceRepository.findById(instance.getId()).orElseThrow();
        assertThat(resumed.getState()).isEqualTo(InstanceStates.ACTIVE);
        assertThat(resumed.getCompletionDue()).isAfterOrEqualTo(originalDue.toInstant());
        assertThat(auditRepository.findBySlaInstanceIdOrderByIdAsc(instance.getId()))
                .anyMatch(e -> "AUTO_RESUMED".equals(e.getEventType()));
    }

    @Test
    void processScopeSlaCreated() throws Exception {
        deployDefinition("""
                {"key":"slaProcessScope","name":"Process scope","slaType":"completion",
                 "businessCalendarType":"24_7","completionDueDateValue":"2",
                 "completionDueDateTimeUnit":"hour","initializationDefinitions":[],
                 "assignmentDefinitions":[],"escalationDefinitions":[],"completionDefinitions":[]}
                """);
        repositoryService.createDeployment()
                .addString("slaProcessScopeProc.bpmn20.xml",
                        bpmn("slaProcessScopeProc", "loanApplicationSLA", "slaProcessScope"))
                .deploy();
        var processInstance = runtimeService.startProcessInstanceByKey("slaProcessScopeProc");
        var instance = instanceRepository
                .findFirstByScopeTypeAndScopeIdOrderByIdDesc("BPMN", processInstance.getId())
                .orElseThrow();
        assertThat(instance.getCompletionDue()).isNotNull();
        assertThat(instance.getReactionDue()).isNull();
    }

    @Test
    void cmmnHumanTaskAndCaseScopeSla() throws Exception {
        deployDefinition("""
                {"key":"slaCaseScope","name":"Case scope","slaType":"completion",
                 "businessCalendarType":"24_7","completionDueDateValue":"3",
                 "completionDueDateTimeUnit":"hour","initializationDefinitions":[],
                 "assignmentDefinitions":[],"escalationDefinitions":[],"completionDefinitions":[]}
                """);
        String cmmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <case id="slaCase" name="SLA Case">
                    <extensionElements><sla:reference key="slaCaseScope"/></extensionElements>
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="planItemReview" definitionRef="reviewTask"/>
                      <humanTask id="reviewTask" name="Review" flowable:assignee="olivia">
                        <extensionElements><sla:reference key="loanApplicationSLA"/></extensionElements>
                      </humanTask>
                    </casePlanModel>
                  </case>
                </definitions>
                """;
        cmmnRepositoryService.createDeployment().addString("sla-case.cmmn", cmmn).deploy();
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey("slaCase").start();
        List<Task> tasks = cmmnTaskService.createTaskQuery().caseInstanceId(caseInstance.getId()).list();
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).getDueDate()).isNotNull();
        var caseSla = instanceRepository
                .findFirstByScopeTypeAndScopeIdOrderByIdDesc("CASE", caseInstance.getId())
                .orElseThrow();
        assertThat(caseSla.getCompletionDue()).isNotNull();
        assertThat(caseSla.getReactionDue()).isNull();
    }

    @Test
    void definitionSnapshotPinsVersion() throws Exception {
        deployDefinition("""
                {"key":"slaPinned","name":"Pinned v1","slaType":"completion","businessCalendarType":"24_7",
                 "completionDueDateValue":"4","completionDueDateTimeUnit":"hour",
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[],"completionDefinitions":[]}
                """);
        Task task = startBpmnTask("slaPinnedProcess", "slaPinned");
        int versionAtCreate = instanceForTask(task.getId()).getDefinitionVersion();
        deployDefinition("""
                {"key":"slaPinned","name":"Pinned v2","slaType":"completion","businessCalendarType":"24_7",
                 "completionDueDateValue":"8","completionDueDateTimeUnit":"hour",
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[],"completionDefinitions":[]}
                """);
        SlaInstanceEntity instance = instanceForTask(task.getId());
        assertThat(instance.getDefinitionVersion()).isEqualTo(versionAtCreate);
        assertThat(definitionService.getRequired("default", "slaPinned", null).version())
                .isEqualTo(versionAtCreate + 1);
    }

    @Test
    void startProcessActionPassesScopeVariables() throws Exception {
        repositoryService.createDeployment()
                .addString("slaChildProcess.bpmn20.xml", bpmn("slaChildProcess", "loanApplicationSLA", null))
                .deploy();
        deployDefinition("""
                {"key":"slaStarter","name":"Starter","slaType":"completion","businessCalendarType":"24_7",
                 "completionDueDateValue":"4","completionDueDateTimeUnit":"hour",
                 "initializationDefinitions":[{"action":"startProcess","condition":"",
                   "actionConfig":{"startProcessPayload":{"key":"slaChildProcess","inParameters":[
                     {"sourceVariable":"customerId","targetVariable":"customerId"}]}}}],
                 "assignmentDefinitions":[],"escalationDefinitions":[],"completionDefinitions":[]}
                """);
        repositoryService.createDeployment()
                .addString("slaStarterProcess.bpmn20.xml", bpmn("slaStarterProcess", "slaStarter", null))
                .deploy();
        runtimeService.startProcessInstanceByKey("slaStarterProcess", Map.of("customerId", "C-1"));
        var children = runtimeService.createProcessInstanceQuery()
                .processDefinitionKey("slaChildProcess").list();
        assertThat(children).isNotEmpty();
        Object scopeType = runtimeService.getVariable(children.get(0).getId(), "flwSlaScopeType");
        Object customerId = runtimeService.getVariable(children.get(0).getId(), "customerId");
        assertThat(scopeType).isEqualTo("TASK");
        assertThat(customerId).isEqualTo("C-1");
    }
}
