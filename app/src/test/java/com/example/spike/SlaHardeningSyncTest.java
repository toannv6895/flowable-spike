package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.sla.api.SlaWorkQuery;
import com.example.spike.sla.application.DbSlaTimerScheduler;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.multilevel.application.MlClockService;
import com.example.spike.sla.multilevel.api.MlViews;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Hardening slice A: the classic SLA instance and its paired
 * multilevel clock share suspend/resume, extension and urgency
 * semantics instead of diverging. Both systems stay; the facade
 * keeps the pair in sync atomically.
 */
@SpringBootTest
class SlaHardeningSyncTest {

    private static final String ML = "/api/sla/multilevel";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private SlaDefinitionService definitionService;
    @Autowired private SlaRuntimeService slaRuntimeService;
    @Autowired private DbSlaTimerScheduler timerScheduler;
    @Autowired private SlaInstanceRepository instanceRepository;
    @Autowired private SlaAuditRepository auditRepository;
    @Autowired private MlClockService clockService;
    @Autowired private SlaWorkQuery workQuery;

    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private void deploy(String key, String extra) throws Exception {
        definitionService.deploy("default", mapper.readTree("""
                {"key":"%s","name":"%s","slaType":"completion",
                 "businessCalendarType":"24_7",
                 "completionDueDateValue":"4",
                 "completionDueDateTimeUnit":"hour",%s
                 "initializationDefinitions":[],
                 "assignmentDefinitions":[],
                 "escalationDefinitions":[],
                 "completionDefinitions":[]}
                """.formatted(key, key, extra)), "alice");
    }

    private Task startTask(String processId, String slaKey) {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review"
                              flowable:assignee="olivia">
                      <extensionElements>
                        <sla:reference key="%s"/>
                      </extensionElements>
                    </userTask>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processId, slaKey);
        repositoryService.createDeployment()
                .addString(processId + ".bpmn20.xml", bpmn).deploy();
        runtimeService.startProcessInstanceByKey(processId);
        return taskService.createTaskQuery()
                .processDefinitionKey(processId).singleResult();
    }

    private SlaInstanceEntity instanceForTask(String taskId) {
        return instanceRepository.findFirstByTaskIdOrderByIdDesc(taskId)
                .orElseThrow();
    }

    private MlViews.ClockView pairedClock(Task task) {
        return clockService.list("default", task.getProcessInstanceId(),
                        null).stream()
                .filter(c -> "STEP".equals(c.level())
                        && c.scopeKey().equals("step:" + task.getId()))
                .findFirst().orElseThrow();
    }

    private JsonNode call(String user, String method, String path,
                          String body, int expected) throws Exception {
        var request = "GET".equals(method) ? get(path) : post(path);
        request.header("X-User", user).header("X-Tenant", "default")
                .header("X-Groups", "access-slas");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        String response = mockMvc.perform(request)
                .andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString();
        return response.isBlank() ? null : mapper.readTree(response);
    }

    @Test
    void classicSuspendAndResumeSyncPairedClock() throws Exception {
        deploy("slaHardSync", """
                "suspendAllowed":true,"suspendAllowedRoles":["assignee"],
                """);
        Task task = startTask("slaHardSyncProcess", "slaHardSync");
        SlaInstanceEntity instance = instanceForTask(task.getId());
        assertThat(pairedClock(task).state()).isEqualTo("RUNNING");

        slaRuntimeService.suspend(instance.getId(), "default", "olivia",
                Set.of(), "waiting for customer");
        assertThat(instanceForTask(task.getId()).getState())
                .isEqualTo(InstanceStates.SUSPENDED);
        MlViews.ClockView paused = pairedClock(task);
        assertThat(paused.state()).isEqualTo("PAUSED");
        assertThat(clockService.pauses("default", paused.id()))
                .anyMatch(p -> p.endedAt() == null
                        && "CLASSIC_SUSPEND".equals(p.reasonCode()));
        assertThat(auditRepository
                .findBySlaInstanceIdOrderByIdAsc(instance.getId()))
                .anyMatch(e -> "CLOCK_SYNC".equals(e.getEventType()));

        slaRuntimeService.resume(instance.getId(), "default", "olivia");
        assertThat(instanceForTask(task.getId()).getState())
                .isEqualTo(InstanceStates.ACTIVE);
        assertThat(pairedClock(task).state()).isEqualTo("RUNNING");
    }

    @Test
    void classicSuspendRejectsUnknownReasonCode() throws Exception {
        deploy("slaHardReason", """
                "suspendAllowed":true,"suspendAllowedRoles":["assignee"],
                """);
        Task task = startTask("slaHardReasonProcess", "slaHardReason");
        SlaInstanceEntity instance = instanceForTask(task.getId());
        assertThatThrownBy(() -> slaRuntimeService.suspend(
                instance.getId(), "default", "olivia", Set.of(),
                new SlaRuntimeService.SuspendCommand(null, "WHATEVER",
                        null, null, null)))
                .hasMessageContaining("reasonCode");
        assertThat(instanceForTask(task.getId()).getState())
                .isEqualTo(InstanceStates.ACTIVE);
        assertThat(pairedClock(task).state()).isEqualTo("RUNNING");
    }

    @Test
    void plannedLongClassicSuspendWithoutApproverRollsBackBoth()
            throws Exception {
        deploy("slaHardLong", """
                "suspendAllowed":true,"suspendAllowedRoles":["assignee"],
                """);
        Task task = startTask("slaHardLongProcess", "slaHardLong");
        SlaInstanceEntity instance = instanceForTask(task.getId());
        // Planned 2000 business minutes > 24h: the multilevel
        // approver rule now gates the classic suspend too, atomically.
        assertThatThrownBy(() -> slaRuntimeService.suspend(
                instance.getId(), "default", "olivia", Set.of(),
                new SlaRuntimeService.SuspendCommand("long wait",
                        "WAITING_CUSTOMER_INFO", "long wait", null,
                        "2000")))
                .hasMessageContaining("approver");
        assertThat(instanceForTask(task.getId()).getState())
                .isEqualTo(InstanceStates.ACTIVE);
        assertThat(pairedClock(task).state()).isEqualTo("RUNNING");
    }

    @Test
    void multilevelPauseAndResumeSyncClassicInstance() throws Exception {
        deploy("slaHardMl", """
                "suspendAllowed":true,"suspendAllowedRoles":["assignee"],
                """);
        Task task = startTask("slaHardMlProcess", "slaHardMl");
        MlViews.ClockView clock = pairedClock(task);

        call("alice", "POST", ML + "/clocks/" + clock.id() + "/pause",
                """
                {"reasonCode":"WAITING_THIRD_PARTY","note":"vendor"}
                """, 200);
        assertThat(pairedClock(task).state()).isEqualTo("PAUSED");
        assertThat(instanceForTask(task.getId()).getState())
                .isEqualTo(InstanceStates.SUSPENDED);

        call("alice", "POST", ML + "/clocks/" + clock.id() + "/resume",
                "{}", 200);
        assertThat(pairedClock(task).state()).isEqualTo("RUNNING");
        assertThat(instanceForTask(task.getId()).getState())
                .isEqualTo(InstanceStates.ACTIVE);
    }

    @Test
    void pauseAfterDeadlineDoesNotEraseBreachOnResume() throws Exception {
        String tenant = "hard-breach";
        // Monday 2026-12-14 08:00 local = 01:00Z, deadline 60 business
        // minutes -> 02:00Z. Pause at 03:00Z (already breached by 1h),
        // resume 04:00Z: deadline shifts at most to the pause start
        // (03:00Z), the breach stands.
        JsonNode clock = call2(tenant, "alice", "POST", ML + "/clocks",
                """
                {"subjectId":"case-breach","level":"CASE",
                 "scopeKey":"case:case-breach","deadlineMinutes":60,
                 "calendarPreset":"standard",
                 "timezone":"Asia/Ho_Chi_Minh","recipient":"lead",
                 "occurredAt":"2026-12-14T01:00:00Z"}
                """, 200);
        long id = clock.get("id").asLong();
        assertThat(clock.get("deadlineAt").asString())
                .isEqualTo("2026-12-14T02:00:00Z");
        JsonNode paused = call2(tenant, "alice", "POST",
                ML + "/clocks/" + id + "/pause",
                """
                {"reasonCode":"WAITING_CUSTOMER_INFO","note":"late",
                 "occurredAt":"2026-12-14T03:00:00Z"}
                """, 200);
        assertThat(paused.get("breached").asBoolean()).isTrue();
        JsonNode resumed = call2(tenant, "alice", "POST",
                ML + "/clocks/" + id + "/resume",
                """
                {"occurredAt":"2026-12-14T04:00:00Z"}
                """, 200);
        assertThat(resumed.get("deadlineAt").asString())
                .isEqualTo("2026-12-14T03:00:00Z");
        assertThat(resumed.get("breached").asBoolean()).isTrue();
    }

    private JsonNode call2(String tenant, String user, String method,
                           String path, String body, int expected)
            throws Exception {
        var request = "GET".equals(method) ? get(path) : post(path);
        request.header("X-User", user).header("X-Tenant", tenant)
                .header("X-Groups", "access-slas");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        String response = mockMvc.perform(request)
                .andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString();
        return response.isBlank() ? null : mapper.readTree(response);
    }

    @Test
    void approvedOverrideExtensionMovesClassicDueToo() throws Exception {
        deploy("slaHardExt", "");
        Task task = startTask("slaHardExtProcess", "slaHardExt");
        Instant dueBefore = instanceForTask(task.getId())
                .getCompletionDue();
        MlViews.ClockView clock = pairedClock(task);

        JsonNode override = call("alice", "POST",
                ML + "/clocks/" + clock.id() + "/overrides",
                """
                {"extensionBusinessMinutes":120,"reason":"approved relief",
                 "expectedVersion":"%d"}
                """.formatted(clock.version()), 200);
        long overrideId = override.get("id").asLong();
        call("bob", "POST", ML + "/overrides/" + overrideId + "/approve",
                """
                {"expectedVersion":"%d"}
                """.formatted(pairedClock(task).version()), 200);

        Instant dueAfter = instanceForTask(task.getId())
                .getCompletionDue();
        assertThat(dueAfter).isEqualTo(dueBefore.plusSeconds(2 * 3600));
        assertThat(auditRepository.findBySlaInstanceIdOrderByIdAsc(
                instanceForTask(task.getId()).getId()))
                .anyMatch(e -> "EXTENSION_APPLIED"
                        .equals(e.getEventType()));
    }

    @Test
    void workUrgencyFlooredByMultilevelClockUrgency() throws Exception {
        deploy("slaHardUrgency", "");
        Task task = startTask("slaHardUrgencyProcess", "slaHardUrgency");
        // Standalone clock carrying high stored urgency for the task.
        call("alice", "POST", ML + "/clocks",
                """
                {"subjectId":"urgency-subject","level":"TASK",
                 "scopeKey":"task:urgency","taskId":"%s",
                 "deadlineMinutes":600,"calendarPreset":"24_7",
                 "timezone":"Asia/Ho_Chi_Minh","recipient":"lead",
                 "initialUrgency":80}
                """.formatted(task.getId()), 200);
        Map<String, SlaWorkQuery.Urgency> urgency = workQuery
                .urgencyForTasks("default",
                        List.of(new SlaWorkQuery.TaskRef(task.getId(),
                                null, 0, Instant.now(), false)),
                        Instant.now());
        assertThat(urgency.get(task.getId()).score())
                .isGreaterThanOrEqualTo(80);
        assertThat(urgency.get(task.getId()).breakdown())
                .anyMatch(c -> "ML_CLOCK_URGENCY".equals(c.code()));
    }

    @Test
    void escalationSuppressedWhileSuspendedFiresAfterResume()
            throws Exception {
        definitionService.deploy("default", mapper.readTree("""
                {"key":"slaHardEsc","name":"Esc","slaType":"completion",
                 "businessCalendarType":"24_7",
                 "completionDueDateValue":"2",
                 "completionDueDateTimeUnit":"second",
                 "suspendAllowed":true,
                 "suspendAllowedRoles":["assignee"],
                 "initializationDefinitions":[],
                 "assignmentDefinitions":[],
                 "escalationDefinitions":[{"stepId":"esc-1",
                   "escalationType":"completion",
                   "escalationRelativeType":"before",
                   "escalationTimeValue":"1",
                   "escalationTimeUnit":"second","action":"priority",
                   "condition":"",
                   "actionConfig":{"priorityPayload":{"value":90}}}],
                 "completionDefinitions":[]}
                """), "alice");
        Task task = startTask("slaHardEscProcess", "slaHardEsc");
        SlaInstanceEntity instance = instanceForTask(task.getId());
        slaRuntimeService.suspend(instance.getId(), "default", "olivia",
                Set.of(), "hold");
        timerScheduler.fireDueTimers(Instant.now().plusSeconds(60));
        Task held = taskService.createTaskQuery().taskId(task.getId())
                .singleResult();
        assertThat(held.getPriority()).isNotEqualTo(90);
        assertThat(instanceForTask(task.getId()).isCompletionBreached())
                .isFalse();

        slaRuntimeService.resume(instance.getId(), "default", "olivia");
        timerScheduler.fireDueTimers(Instant.now().plusSeconds(60));
        Task after = taskService.createTaskQuery().taskId(task.getId())
                .singleResult();
        assertThat(after.getPriority()).isEqualTo(90);
    }
}
