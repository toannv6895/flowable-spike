package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import com.example.spike.serviceregistry.api.ParameterMapping;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.multilevel.api.MlRequests;
import com.example.spike.sla.multilevel.api.MlViews;
import com.example.spike.sla.multilevel.application.MlClockLifecycleFacade;
import com.example.spike.sla.multilevel.application.MlClockService;
import com.example.spike.sla.api.MlConstants;
import com.example.spike.sla.api.MlEscalationEvents;
import com.example.spike.sla.operationaltimeout.application.OperationalTimeoutService;
import com.example.spike.sla.operationaltimeout.domain.OperationalTimeoutConstants;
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
import org.springframework.context.ApplicationEventPublisher;

/**
 * AG-1 integration wiring regression: SLA definition references in
 * real CMMN/BPMN lifecycles open/close multilevel clocks, Work
 * executes assignment actions against real tasks, and Service
 * Registry machine calls run under an operational timeout.
 */
@SpringBootTest(properties = {
        "sla.multilevel.scheduler-enabled=false",
        "sla.operational-timeout.scheduler-enabled=false"})
class SlaIntegrationWiringTest {

    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private CmmnTaskService cmmnTaskService;
    @Autowired private SlaDefinitionService definitionService;
    @Autowired private SlaRuntimeService slaRuntimeService;
    @Autowired private SlaInstanceRepository instanceRepository;
    @Autowired private MlClockService clockService;
    @Autowired private MlClockLifecycleFacade clockFacade;
    @Autowired private ServiceDefinitionService serviceRegistry;
    @Autowired private ServiceExecutionService serviceExecutor;
    @Autowired private OperationalTimeoutService timeoutService;
    @Autowired private ApplicationEventPublisher eventPublisher;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String suffix = String.valueOf(System.nanoTime());

    private void deploySla(String key, int completionHours, int reactionHours)
            throws Exception {
        definitionService.deploy("default", objectMapper.readTree("""
                {"key":"%s","name":"%s","slaType":"all","businessCalendarType":"24_7",
                 "completionDueDateValue":"%d","completionDueDateTimeUnit":"hour",
                 "inProgressStartDueDateValue":"%d","inProgressStartDueDateTimeUnit":"hour",
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[],"completionDefinitions":[]}
                """.formatted(key, key, completionHours, reactionHours)), "olivia");
    }

    private List<MlViews.ClockView> clocks(String subjectId) {
        return clockService.list("default", subjectId, null);
    }

    private MlViews.ClockView clock(String subjectId, String level) {
        return clocks(subjectId).stream()
                .filter(c -> level.equals(c.level()))
                .reduce((a, b) -> b)
                .orElseThrow(() -> new AssertionError(
                        "no " + level + " clock for subject " + subjectId));
    }


    // SLA completion runs on the after-commit executor
    // (prod-blocker 2026-12-23), so poll briefly for the state.
    private MlViews.ClockView awaitClock(String subjectId, String level,
                                         String state) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        MlViews.ClockView view = clock(subjectId, level);
        while (!state.equals(view.state())
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
            view = clock(subjectId, level);
        }
        return view;
    }

    private String cmmn(String caseId, String caseSla, String stageSla,
                        String taskSla) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <case id="%s" name="Wiring Case">
                    <extensionElements><sla:reference key="%s"/></extensionElements>
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="planItemStage" definitionRef="reviewStage"/>
                      <stage id="reviewStage" name="Review stage">
                        <extensionElements><sla:reference key="%s"/></extensionElements>
                        <planItem id="planItemReview" definitionRef="reviewTask"/>
                        <humanTask id="reviewTask" name="Review" flowable:assignee="olivia">
                          <extensionElements><sla:reference key="%s"/></extensionElements>
                        </humanTask>
                      </stage>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(caseId, caseSla, stageSla, taskSla);
    }

    @Test
    void caseStageTaskClocksOpenAndCloseWithLifecycle() throws Exception {
        String caseSla = "wireCase" + suffix;
        String stageSla = "wireStage" + suffix;
        String taskSla = "wireTask" + suffix;
        deploySla(caseSla, 8, 2);
        deploySla(stageSla, 4, 1);
        deploySla(taskSla, 2, 1);
        String caseId = "wireCaseProc" + suffix;
        cmmnRepositoryService.createDeployment()
                .addString(caseId + ".cmmn", cmmn(caseId, caseSla, stageSla, taskSla))
                .deploy();
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey(caseId).start();
        String subject = caseInstance.getId();

        // Panel subject = case id: all three levels visible there.
        assertThat(clocks(subject)).extracting(MlViews.ClockView::level)
                .containsExactlyInAnyOrder("CASE", "STAGE", "TASK");
        MlViews.ClockView caseClock = clock(subject, "CASE");
        assertThat(caseClock.state()).isEqualTo(MlConstants.STATE_RUNNING);
        assertThat(caseClock.deadlineMinutes()).isEqualTo(8 * 60);
        assertThat(caseClock.goalMinutes()).isEqualTo(2 * 60);
        assertThat(clock(subject, "STAGE").scopeKey()).isEqualTo("reviewStage");
        assertThat(clock(subject, "STAGE").deadlineMinutes()).isEqualTo(4 * 60);

        List<Task> tasks = cmmnTaskService.createTaskQuery()
                .caseInstanceId(subject).list();
        assertThat(tasks).hasSize(1);
        assertThat(clock(subject, "TASK").taskId()).isEqualTo(tasks.get(0).getId());

        // Completing the human task closes TASK (and the stage/case
        // scopes that end with it) — nothing stays RUNNING.
        cmmnTaskService.complete(tasks.get(0).getId());
        assertThat(awaitClock(subject, "TASK",
                MlConstants.STATE_COMPLETED).state())
                .isEqualTo(MlConstants.STATE_COMPLETED);
        long allClosedDeadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < allClosedDeadline
                && !clocks(subject).stream().allMatch(
                        c -> MlConstants.CLOSED_STATES.contains(c.state()))) {
            Thread.sleep(50);
        }
        assertThat(clocks(subject))
                .allMatch(c -> MlConstants.CLOSED_STATES.contains(c.state()));

        // Stage re-entry after exit opens the next run, not a conflict.
        MlViews.ClockView reentered = clockFacade.enter("default", "olivia",
                new MlRequests.CreateClock(subject, null, null,
                        MlConstants.LEVEL_STAGE, "reviewStage", null,
                        MlConstants.ANCHOR_SELF, "60", "240", null, null, null,
                        "24_7", null, null, null, "olivia", null, null,
                        Instant.now()));
        assertThat(reentered.runNumber()).isEqualTo(2);
        assertThat(reentered.state()).isEqualTo(MlConstants.STATE_RUNNING);
        // Producer retry of the same enter is idempotent.
        MlViews.ClockView retry = clockFacade.enter("default", "olivia",
                new MlRequests.CreateClock(subject, null, null,
                        MlConstants.LEVEL_STAGE, "reviewStage", null,
                        MlConstants.ANCHOR_SELF, "60", "240", null, null, null,
                        "24_7", null, null, null, "olivia", null, null,
                        Instant.now()));
        assertThat(retry.id()).isEqualTo(reentered.id());
        clockFacade.exit("default", "olivia", subject, MlConstants.LEVEL_STAGE,
                "reviewStage", MlConstants.STATE_COMPLETED, Instant.now());
    }

    @Test
    void processStepClocksAndTaskCompleteClosesStepOnly() throws Exception {
        String processSla = "wireProcess" + suffix;
        String stepSla = "wireStep" + suffix;
        deploySla(processSla, 6, 1);
        deploySla(stepSla, 2, 1);
        String processId = "wireProc" + suffix;
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <extensionElements><sla:reference key="%s"/></extensionElements>
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia">
                      <extensionElements><sla:reference key="%s"/></extensionElements>
                    </userTask>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processId, processSla, stepSla);
        repositoryService.createDeployment()
                .addString(processId + ".bpmn20.xml", bpmn).deploy();
        var processInstance = runtimeService.startProcessInstanceByKey(processId);
        String subject = processInstance.getId();
        assertThat(clocks(subject)).extracting(MlViews.ClockView::level)
                .containsExactlyInAnyOrder("PROCESS", "STEP");
        // STEP overrides PROCESS while the step task runs.
        assertThat(clock(subject, "PROCESS").overridden()).isTrue();

        Task task = taskService.createTaskQuery()
                .processInstanceId(subject).singleResult();
        taskService.complete(task.getId());
        assertThat(awaitClock(subject, "STEP",
                MlConstants.STATE_COMPLETED).state())
                .isEqualTo(MlConstants.STATE_COMPLETED);
        // Process ended with the task: PROCESS clock closed too.
        assertThat(awaitClock(subject, "PROCESS",
                MlConstants.STATE_COMPLETED).state())
                .isEqualTo(MlConstants.STATE_COMPLETED);
    }

    @Test
    void createInstanceRetryDoesNotDuplicateInstanceOrClock() throws Exception {
        String sla = "wireRetry" + suffix;
        deploySla(sla, 4, 1);
        String scopeId = "wire-retry-case-" + suffix;
        var binding = new SlaRuntimeService.ScopeBinding("default",
                ScopeTypes.CASE, scopeId, null, null, scopeId, "olivia",
                Instant.now());
        var first = slaRuntimeService.createInstance(sla, null, binding);
        var second = slaRuntimeService.createInstance(sla, null, binding);
        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(instanceRepository
                .findByTenantIdAndScopeIdOrderByIdDesc("default", scopeId))
                .hasSize(1);
        assertThat(clocks(scopeId)).hasSize(1);
        slaRuntimeService.onScopeCompleted(ScopeTypes.CASE, scopeId, "olivia");
        assertThat(clock(scopeId, "CASE").state())
                .isEqualTo(MlConstants.STATE_COMPLETED);
    }

    @Test
    void assignmentActionReassignsAndResolvesRealTaskTenantSafe()
            throws Exception {
        String stepSla = "wireAssign" + suffix;
        deploySla(stepSla, 2, 1);
        String processId = "wireAssignProc" + suffix;
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia">
                      <extensionElements><sla:reference key="%s"/></extensionElements>
                    </userTask>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processId, stepSla);
        repositoryService.createDeployment()
                .addString(processId + ".bpmn20.xml", bpmn).deploy();
        var processInstance = runtimeService.startProcessInstanceByKey(processId);
        Task task = taskService.createTaskQuery()
                .processInstanceId(processInstance.getId()).singleResult();
        assertThat(task.getAssignee()).isEqualTo("olivia");

        // Cross-tenant event must not touch the task. The failure
        // propagates after audit (F-QA-1) so a pending-tracked
        // signal would stay PENDING for replay, not mark DONE.
        assertThatThrownBy(() -> eventPublisher.publishEvent(
                new MlEscalationEvents.AssignmentActionRequested(
                        "other-tenant", 1L, processInstance.getId(), "STEP",
                        "step:" + task.getId(), task.getId(), "DEADLINE",
                        MlConstants.ACTION_REASSIGN, "mallory",
                        Instant.now())))
                .isInstanceOf(IllegalStateException.class);
        assertThat(taskService.createTaskQuery().taskId(task.getId())
                .singleResult().getAssignee()).isEqualTo("olivia");

        // Real reassign through the Work listener.
        eventPublisher.publishEvent(new MlEscalationEvents
                .AssignmentActionRequested("default", 1L,
                        processInstance.getId(), "STEP", "step:" + task.getId(),
                        task.getId(), "DEADLINE", MlConstants.ACTION_REASSIGN,
                        "manager", Instant.now()));
        assertThat(taskService.createTaskQuery().taskId(task.getId())
                .singleResult().getAssignee()).isEqualTo("manager");

        // Resolve completes the real task (and its STEP clock).
        eventPublisher.publishEvent(new MlEscalationEvents
                .AssignmentActionRequested("default", 1L,
                        processInstance.getId(), "STEP", "step:" + task.getId(),
                        task.getId(), "PASSED_1", MlConstants.ACTION_RESOLVE,
                        "manager", Instant.now()));
        assertThat(taskService.createTaskQuery().taskId(task.getId())
                .singleResult()).isNull();
        assertThat(awaitClock(processInstance.getId(), "STEP",
                MlConstants.STATE_COMPLETED).state())
                .isEqualTo(MlConstants.STATE_COMPLETED);
    }

    @Test
    void evaluateDeadlineReassignsThroughWorkListener() {
        // A TASK clock already past its deadline: evaluate publishes
        // REASSIGN, the multilevel listener forwards it after commit
        // and the Work listener reassigns the real task.
        String processId = "wireEvalProc" + suffix;
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processId);
        repositoryService.createDeployment()
                .addString(processId + ".bpmn20.xml", bpmn).deploy();
        var processInstance = runtimeService.startProcessInstanceByKey(processId);
        Task task = taskService.createTaskQuery()
                .processInstanceId(processInstance.getId()).singleResult();

        MlViews.ClockView clock = clockFacade.enter("default", "olivia",
                new MlRequests.CreateClock(processInstance.getId(), null, null,
                        MlConstants.LEVEL_TASK, "task:" + task.getId(),
                        task.getId(), MlConstants.ANCHOR_SELF, null, "1",
                        null, null, null, "24_7", null, null, null, "manager",
                        null, null, Instant.now().minusSeconds(180)));
        clockService.evaluate("default", "system-scheduler", clock.id(),
                new MlRequests.Evaluate(Instant.now(), null, null));
        assertThat(taskService.createTaskQuery().taskId(task.getId())
                .singleResult().getAssignee()).isEqualTo("manager");
        taskService.complete(task.getId());
    }

    @Test
    void serviceCallRegistersAndCompletesOperationalTimeout() {
        String serviceKey = "wireCalc" + suffix;
        serviceRegistry.deploy(new ServiceDefinition(serviceKey, "calc",
                "SCRIPT", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("vat", new ServiceDefinition.OperationDefinition("vat",
                        "execute", null, null, Map.of(), null,
                        List.of(new ServiceDefinition.ParameterDef("amount",
                                "double", true, null)),
                        List.of(), List.of(), "{'total': #amount * 1.21}",
                        null, null))));
        Map<String, Object> vars = new java.util.HashMap<>(Map.of("amount", 100.0));
        serviceExecutor.execute(serviceKey, "vat",
                List.of(new ParameterMapping("amount", "amount", null, null,
                        null, null, null)),
                List.of(), List.of(), vars::get, vars::put);

        var completed = timeoutService.list("default",
                OperationalTimeoutConstants.STATE_COMPLETED, 50).items()
                .stream().filter(t -> serviceKey.equals(t.serviceKey()))
                .toList();
        assertThat(completed).hasSize(1);
        assertThat(completed.get(0).operationKey()).isEqualTo("vat");
        assertThat(completed.get(0).scopeType()).isEqualTo("SERVICE_CALL");

        // A failing call records FAILED and still propagates.
        String failKey = "wireFail" + suffix;
        serviceRegistry.deploy(new ServiceDefinition(failKey, "fail",
                "SCRIPT", "default", 0, null,
                ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of("boom", new ServiceDefinition.OperationDefinition("boom",
                        "execute", null, null, Map.of(), null, List.of(),
                        List.of(), List.of(), "#undefinedBean.missing()",
                        null, null))));
        assertThatThrownBy(() -> serviceExecutor.execute(failKey, "boom",
                List.of(), List.of(), List.of(), vars::get, vars::put))
                .isInstanceOf(RuntimeException.class);
        var failed = timeoutService.list("default",
                OperationalTimeoutConstants.STATE_FAILED, 50).items()
                .stream().filter(t -> failKey.equals(t.serviceKey()))
                .toList();
        assertThat(failed).hasSize(1);
    }
}
