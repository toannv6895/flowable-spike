package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.example.spike.modeling.application.ModelingValidationService;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * SLA surface backend: due-date preview endpoint, Work-list indicator
 * status transitions, case/process SLA summary, definition audit and the
 * BPMN slaKey reference warning.
 */
@SpringBootTest
class SlaPreviewIndicatorTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private CmmnRepositoryService cmmnRepositoryService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private SlaInstanceRepository instanceRepository;
    @Autowired private SlaAuditRepository auditRepository;
    @Autowired private ModelingValidationService validationService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B builder, String tenant,
                                                                     String groups) {
        return builder.header(USER, "olivia").header(TENANT, tenant).header(GROUPS, groups);
    }

    private JsonNode preview(String tenant, String definitionJson, String startAt) throws Exception {
        String body = "{\"definition\":" + definitionJson
                + (startAt == null ? "" : ",\"startAt\":\"" + startAt + "\"") + "}";
        String response = mockMvc.perform(as(post("/api/sla/definitions/previewSla/preview"),
                        tenant, "access-slas")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    private boolean hasProblem(JsonNode preview, String problemId) {
        for (JsonNode problem : preview.get("problems")) {
            if (problemId.equals(problem.get("problemId").asString())) {
                return true;
            }
        }
        return false;
    }

    /** Mon-Fri 08:00-12:00 + 13:00-17:00 Asia/Ho_Chi_Minh, reaction 30m. */
    private String workingWeekDefinition(String completionValue, String holidayKey) {
        String day = "[{\"start\":\"08:00\",\"end\":\"12:00\"},{\"start\":\"13:00\",\"end\":\"17:00\"}]";
        return """
                {"key":"previewSla","name":"Preview","slaType":"all",
                 "businessCalendarType":"working_week",
                 "workingWeekIntervals":{"MONDAY":%s,"TUESDAY":%s,"WEDNESDAY":%s,
                   "THURSDAY":%s,"FRIDAY":%s},
                 "timezone":"Asia/Ho_Chi_Minh"%s,
                 "completionDueDateValue":"%s","completionDueDateTimeUnit":"hour",
                 "inProgressStartDueDateValue":"30","inProgressStartDueDateTimeUnit":"minute",
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[],"completionDefinitions":[]}
                """.formatted(day, day, day, day, day,
                holidayKey == null ? "" : ",\"holidayCalendarKey\":\"" + holidayKey + "\"",
                completionValue);
    }

    @Test
    void previewWorkingWeekSkipsWeekendAndLunch() throws Exception {
        // Fri 2026-12-18 16:00 local (09:00Z): reaction +30m same day;
        // completion +2h = Fri 16:00-17:00 + Mon 08:00-09:00 local.
        JsonNode friday = preview("preview-tenant", workingWeekDefinition("2", null),
                "2026-12-18T09:00:00Z");
        assertThat(friday.get("problems").isEmpty()).isTrue();
        assertThat(friday.get("startAt").asString()).isEqualTo("2026-12-18T09:00:00Z");
        assertThat(friday.get("reactionDue").asString()).isEqualTo("2026-12-18T09:30:00Z");
        assertThat(friday.get("completionDue").asString()).isEqualTo("2026-12-21T02:00:00Z");
        assertThat(friday.get("timezone").asString()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(friday.get("businessCalendarType").asString()).isEqualTo("working_week");

        // Mon 11:30 local (04:30Z) +1h excludes the 12:00-13:00 lunch break.
        JsonNode lunch = preview("preview-tenant", workingWeekDefinition("1", null),
                "2026-12-21T04:30:00Z");
        assertThat(lunch.get("completionDue").asString()).isEqualTo("2026-12-21T06:30:00Z");
    }

    @Test
    void previewUsesTenantHolidayCalendarOnly() throws Exception {
        mockMvc.perform(as(post("/api/sla/holiday-calendars"), "preview-holiday", "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"preview-holidays","name":"Preview holidays",
                                 "holidays":[{"name":"Off Monday","month":12,"day":21,"year":2026,
                                              "recurring":false}]}
                                """))
                .andExpect(status().isOk());

        // Monday 2026-12-21 is a holiday in this tenant: completion lands Tuesday.
        JsonNode withHoliday = preview("preview-holiday",
                workingWeekDefinition("2", "preview-holidays"), "2026-12-18T09:00:00Z");
        assertThat(withHoliday.get("problems").isEmpty()).isTrue();
        assertThat(withHoliday.get("holidayCalendarKey").asString()).isEqualTo("preview-holidays");
        assertThat(withHoliday.get("completionDue").asString()).isEqualTo("2026-12-22T02:00:00Z");

        // Another tenant cannot see that calendar: problem + no holiday applied.
        JsonNode otherTenant = preview("preview-other",
                workingWeekDefinition("2", "preview-holidays"), "2026-12-18T09:00:00Z");
        assertThat(hasProblem(otherTenant, "holidayCalendarNotFound")).isTrue();
        assertThat(otherTenant.get("completionDue").asString()).isEqualTo("2026-12-21T02:00:00Z");
    }

    @Test
    void previewAlwaysCalendarAndExpressionDue() throws Exception {
        String always = """
                {"key":"previewSla","name":"Preview","slaType":"all",
                 "businessCalendarType":"24_7",
                 "completionDueDateValue":"4","completionDueDateTimeUnit":"hour",
                 "inProgressStartDueDateValue":"1","inProgressStartDueDateTimeUnit":"hour",
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[],"completionDefinitions":[]}
                """;
        // Saturday start: 24/7 is plain elapsed time, default timezone echoed.
        JsonNode plain = preview("preview-tenant", always, "2026-12-19T00:00:00Z");
        assertThat(plain.get("problems").isEmpty()).isTrue();
        assertThat(plain.get("reactionDue").asString()).isEqualTo("2026-12-19T01:00:00Z");
        assertThat(plain.get("completionDue").asString()).isEqualTo("2026-12-19T04:00:00Z");
        assertThat(plain.get("timezone").asString()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(plain.get("businessCalendarValue").isNull()).isTrue();

        String expression = """
                {"key":"previewSla","name":"Preview","slaType":"all",
                 "businessCalendarType":"24_7",
                 "completionDueDateExpression":"${amount * 2}",
                 "completionDueDateTimeUnit":"hour",
                 "inProgressStartDueDateValue":"1","inProgressStartDueDateTimeUnit":"hour",
                 "initializationDefinitions":[],"assignmentDefinitions":[],
                 "escalationDefinitions":[],"completionDefinitions":[]}
                """;
        JsonNode expr = preview("preview-tenant", expression, "2026-12-19T00:00:00Z");
        assertThat(expr.get("completionDue").isNull()).isTrue();
        assertThat(hasProblem(expr, "expressionDueNotPreviewable")).isTrue();
        assertThat(expr.get("reactionDue").asString()).isEqualTo("2026-12-19T01:00:00Z");
    }

    @Test
    void previewProblemsInsteadOfErrorsAndPermission() throws Exception {
        mockMvc.perform(as(post("/api/sla/definitions/previewSla/preview"),
                        "preview-tenant", "users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definition\":{}}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SLA_FORBIDDEN"));

        // Invalid definition: 200 with problems, uncomputable dues null.
        JsonNode invalid = preview("preview-tenant", """
                {"key":"previewSla","name":"Preview","slaType":"completion",
                 "businessCalendarType":"24_7","timezone":"Not/AZone"}
                """, "2026-12-19T00:00:00Z");
        assertThat(hasProblem(invalid, "missingCompletionTimeConfig")).isTrue();
        assertThat(hasProblem(invalid, "invalidTimezone")).isTrue();
        assertThat(invalid.get("completionDue").isNull()).isTrue();
        assertThat(invalid.get("reactionDue").isNull()).isTrue();

        JsonNode badStart = preview("preview-tenant", workingWeekDefinition("2", null),
                "not-a-date");
        assertThat(hasProblem(badStart, "invalidStartAt")).isTrue();
        assertThat(badStart.get("startAt").isNull()).isTrue();
        assertThat(badStart.get("completionDue").isNull()).isTrue();
    }

    private void deploySla(String tenant, String key, String slaType,
                           String completionHours, String reactionHours) throws Exception {
        String reaction = reactionHours == null ? ""
                : ",\"inProgressStartDueDateValue\":\"" + reactionHours
                        + "\",\"inProgressStartDueDateTimeUnit\":\"hour\"";
        mockMvc.perform(as(post("/api/sla/definitions"), tenant, "access-slas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"key":"%s","name":"%s","slaType":"%s",
                                 "businessCalendarType":"24_7",
                                 "completionDueDateValue":"%s","completionDueDateTimeUnit":"hour"%s,
                                 "initializationDefinitions":[],"assignmentDefinitions":[],
                                 "escalationDefinitions":[],"completionDefinitions":[]}
                                """.formatted(key, key, slaType, completionHours, reaction)))
                .andExpect(status().isOk());
    }

    private String bpmn(String processId, String processSlaKey, String taskSlaKey) {
        String processExt = processSlaKey == null ? ""
                : "<extensionElements><sla:reference key=\"" + processSlaKey
                        + "\"/></extensionElements>";
        String taskExt = taskSlaKey == null ? ""
                : "<extensionElements><sla:reference key=\"" + taskSlaKey
                        + "\"/></extensionElements>";
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" isExecutable="true">%s
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia">%s</userTask>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processId, processExt, taskExt);
    }

    private JsonNode workItem(String path, String tenant, String idField, String id) throws Exception {
        String body = mockMvc.perform(as(get(path), tenant, "access-forms"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (JsonNode item : objectMapper.readTree(body).get("items")) {
            if (id.equals(item.path(idField).asString())) {
                return item;
            }
        }
        return null;
    }

    @Test
    void indicatorStatusTransitionsOnWorkTaskList() throws Exception {
        String tenant = "sla-indicator";
        deploySla(tenant, "indicatorSla", "all", "100", "50");
        repositoryService.createDeployment().tenantId(tenant)
                .addString("indicator.bpmn20.xml", bpmn("indicatorProcess", null, "indicatorSla"))
                .deploy();
        var process = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey("indicatorProcess").tenantId(tenant).start();
        String taskId = taskService.createTaskQuery()
                .processInstanceId(process.getId()).singleResult().getId();
        SlaInstanceEntity instance = instanceRepository
                .findFirstByTaskIdOrderByIdDesc(taskId).orElseThrow();
        Instant now = Instant.now();

        // onTrack: 90h of a 100h reaction window remains.
        instance.setCreatedAt(now.minus(10, ChronoUnit.HOURS));
        instance.setReactionDue(now.plus(90, ChronoUnit.HOURS));
        instance.setCompletionDue(now.plus(190, ChronoUnit.HOURS));
        instanceRepository.save(instance);
        JsonNode sla = workItem("/api/work/tasks", tenant, "taskId", taskId).get("sla");
        assertThat(sla.get("state").asString()).isEqualTo("ACTIVE");
        assertThat(sla.get("status").asString()).isEqualTo("onTrack");
        assertThat(sla.get("definitionKey").asString()).isEqualTo("indicatorSla");
        assertThat(sla.get("definitionVersion").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(sla.get("dueAt").asString()).isEqualTo(sla.get("reactionDue").asString());
        assertThat(sla.get("minutesRemaining").asLong()).isBetween(5390L, 5400L);
        assertThat(sla.get("breached").asBoolean()).isFalse();
        assertThat(sla.get("timezone").asString()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(sla.get("suspendedAt").isNull()).isTrue();
        assertThat(sla.get("suspendedTotalSeconds").asLong()).isZero();

        // atRisk by the 25% rule: 20h of 100h remains (more than 4h).
        instance.setCreatedAt(now.minus(80, ChronoUnit.HOURS));
        instance.setReactionDue(now.plus(20, ChronoUnit.HOURS));
        instanceRepository.save(instance);
        sla = workItem("/api/work/tasks", tenant, "taskId", taskId).get("sla");
        assertThat(sla.get("status").asString()).isEqualTo("atRisk");

        // Fresh 4h window with 3h left is onTrack, not atRisk (W2-GEN-3:
        // the old fixed 4h rule flagged it immediately).
        instance.setCreatedAt(now.minus(1, ChronoUnit.HOURS));
        instance.setReactionDue(now.plus(3, ChronoUnit.HOURS));
        instanceRepository.save(instance);
        sla = workItem("/api/work/tasks", tenant, "taskId", taskId).get("sla");
        assertThat(sla.get("status").asString()).isEqualTo("onTrack");

        // breached: pending reaction due already past, minutes negative.
        instance.setReactionDue(now.minus(30, ChronoUnit.MINUTES));
        instanceRepository.save(instance);
        sla = workItem("/api/work/tasks", tenant, "taskId", taskId).get("sla");
        assertThat(sla.get("status").asString()).isEqualTo("breached");
        assertThat(sla.get("breached").asBoolean()).isTrue();
        assertThat(sla.get("minutesRemaining").asLong()).isBetween(-35L, -30L);

        // Reacted: pending due becomes completion.
        instance.setReactionActual(now.minus(10, ChronoUnit.MINUTES));
        instance.setCreatedAt(now.minus(10, ChronoUnit.HOURS));
        instance.setCompletionDue(now.plus(90, ChronoUnit.HOURS));
        instanceRepository.save(instance);
        sla = workItem("/api/work/tasks", tenant, "taskId", taskId).get("sla");
        assertThat(sla.get("status").asString()).isEqualTo("onTrack");
        assertThat(sla.get("dueAt").asString()).isEqualTo(sla.get("completionDue").asString());

        // suspended: minutes frozen at suspend time, total includes current.
        instance.setState("SUSPENDED");
        instance.setSuspendedAt(now.minus(2, ChronoUnit.HOURS));
        instance.setSuspendedTotalSeconds(3600);
        instance.setCompletionDue(now.plus(10, ChronoUnit.HOURS));
        instanceRepository.save(instance);
        sla = workItem("/api/work/tasks", tenant, "taskId", taskId).get("sla");
        assertThat(sla.get("status").asString()).isEqualTo("suspended");
        assertThat(sla.get("minutesRemaining").asLong()).isBetween(715L, 720L);
        assertThat(sla.get("suspendedTotalSeconds").asLong())
                .isBetween(3600L + 7190L, 3600L + 7210L);
        assertThat(sla.get("suspendedAt").isNull()).isFalse();

        instance.setState("COMPLETED");
        instance.setSuspendedAt(null);
        instanceRepository.save(instance);
        sla = workItem("/api/work/tasks", tenant, "taskId", taskId).get("sla");
        assertThat(sla.get("status").asString()).isEqualTo("completed");
    }

    @Test
    void caseAndProcessInstancesCarrySlaSummary() throws Exception {
        String tenant = "sla-scope";
        deploySla(tenant, "scopeSla", "completion", "100", null);
        repositoryService.createDeployment().tenantId(tenant)
                .addString("scope.bpmn20.xml", bpmn("scopeProcess", "scopeSla", null))
                .addString("plain.bpmn20.xml", bpmn("plainProcess", null, null))
                .deploy();
        var scoped = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey("scopeProcess").tenantId(tenant).start();
        var plain = runtimeService.createProcessInstanceBuilder()
                .processDefinitionKey("plainProcess").tenantId(tenant).start();

        JsonNode scopedRow = workItem("/api/work/process-instances", tenant, "id", scoped.getId());
        assertThat(scopedRow.get("sla").get("definitionKey").asString()).isEqualTo("scopeSla");
        assertThat(scopedRow.get("sla").get("status").asString()).isEqualTo("onTrack");
        assertThat(scopedRow.get("sla").get("dueAt").asString())
                .isEqualTo(scopedRow.get("sla").get("completionDue").asString());
        assertThat(scopedRow.get("sla").get("reactionDue").isNull()).isTrue();
        JsonNode plainRow = workItem("/api/work/process-instances", tenant, "id", plain.getId());
        assertThat(plainRow.get("sla").isNull()).isTrue();

        String cmmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                             xmlns:flowable="http://flowable.org/cmmn"
                             xmlns:sla="http://example.com/sla"
                             targetNamespace="http://example.com/spike">
                  <case id="scopeCase" name="Scope Case">
                    <extensionElements><sla:reference key="scopeSla"/></extensionElements>
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="planItemReview" definitionRef="reviewTask"/>
                      <humanTask id="reviewTask" name="Review" flowable:assignee="olivia"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """;
        cmmnRepositoryService.createDeployment().tenantId(tenant)
                .addString("scope-case.cmmn", cmmn).deploy();
        var caseInstance = cmmnRuntimeService.createCaseInstanceBuilder()
                .caseDefinitionKey("scopeCase").tenantId(tenant).start();
        JsonNode caseRow = workItem("/api/work/case-instances", tenant, "id", caseInstance.getId());
        assertThat(caseRow).isNotNull();
        assertThat(caseRow.get("sla").get("definitionKey").asString()).isEqualTo("scopeSla");
        assertThat(caseRow.get("sla").get("status").asString()).isEqualTo("onTrack");
        assertThat(caseRow.get("sla").get("minutesRemaining").asLong())
                .isBetween(5990L, 6000L);
    }

    @Test
    void definitionDeployAndDeleteAreAudited() throws Exception {
        String tenant = "sla-audit";
        deploySla(tenant, "auditSla", "completion", "4", null);
        assertThat(auditRepository.findByTenantIdOrderByIdDesc(tenant))
                .anyMatch(e -> "DEFINITION_DEPLOYED".equals(e.getEventType())
                        && e.getDetail() != null && e.getDetail().contains("auditSla"));

        mockMvc.perform(as(delete("/api/sla/definitions/auditSla"), tenant, "access-slas"))
                .andExpect(status().isNoContent());
        assertThat(auditRepository.findByTenantIdOrderByIdDesc(tenant))
                .anyMatch(e -> "DEFINITION_DELETED".equals(e.getEventType())
                        && "auditSla".equals(e.getDetail()));
    }

    @Test
    void bpmnValidatorErrorsOnUnknownSlaKey() throws Exception {
        String tenant = "sla-bpmn-validate";
        JsonNode content = objectMapper.readTree("""
                {"nodes":[
                   {"id":"start","type":"startEvent","props":{}},
                   {"id":"review","type":"userTask","props":{"slaKey":"noSuchSla"}},
                   {"id":"end","type":"endEvent","props":{}}],
                 "edges":[
                   {"id":"f1","source":"start","target":"review"},
                   {"id":"f2","source":"review","target":"end"}]}
                """);
        var unknown = validationService.validate(tenant, "bpmn", "validateProcess", content, null);
        assertThat(unknown.problems())
                .anyMatch(p -> "BPMN_SLA_REFERENCE_NOT_FOUND".equals(p.id())
                        // Error, not warning: a dangling SLA
                        // reference fails process start, so validate
                        // blocks deploy first (wave2 vote2 runtime-2).
                        && "error".equals(p.severity()));

        deploySla(tenant, "noSuchSla", "completion", "4", null);
        var known = validationService.validate(tenant, "bpmn", "validateProcess", content, null);
        assertThat(known.problems())
                .noneMatch(p -> "BPMN_SLA_REFERENCE_NOT_FOUND".equals(p.id()));
    }
}
