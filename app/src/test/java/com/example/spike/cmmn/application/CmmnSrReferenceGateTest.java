package com.example.spike.cmmn.application;

import com.example.spike.engineshared.application.Step7cDevAFakes;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.application.ModelingDefinitionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * W2-BPMN-REV-IDREF15 (probe 2026-12-22): the shared deploy
 * compiler (ModelTypeTaskCompiler) rejects a CMMN task carrying
 * two sr:reference kinds, or an audit task without auditType,
 * with 422 — so CmmnValidator must name the same conflicts at
 * validate time, in the editor graph and in the XML, exactly
 * like BpmnValidator does (§7.1 validate ⇔ deployable).
 */
class CmmnSrReferenceGateTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private CmmnValidator validator() {
        NotificationDefinitionRepository notifications =
                mock(NotificationDefinitionRepository.class);
        when(notifications
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        DecisionServiceDefinitionRepository decisions =
                mock(DecisionServiceDefinitionRepository.class);
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.exists(anyString(), anyString(),
                anyString())).thenReturn(true);
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(definitions, null, null,
                        null, Step7cDevAFakes.decisionCatalog(decisions),
                        Step7cDevAFakes.notificationCatalog(notifications),
                        Step7cDevAFakes.decisionServiceCatalog(decisions)), new ModelTypeTaskCompiler());
    }

    private List<ValidationProblem> validate(String tag,
            String props, String srAttrs) throws Exception {
        String key = "idref15Case";
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/"
                + "20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "id=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"" + key + "\" name=\"" + key
                + "\"><cmmn:casePlanModel id=\"plan\" name=\"Plan\" "
                + "autoComplete=\"true\">"
                + "<cmmn:planItem id=\"pi_t1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:" + tag + " id=\"t1\" name=\"T1\">"
                + "<cmmn:extensionElements><sr:reference "
                + srAttrs + "/></cmmn:extensionElements>"
                + "</cmmn:" + tag + ">"
                + "</cmmn:casePlanModel></cmmn:case>"
                + "</cmmn:definitions>";
        String content = "{\"nodes\":[{\"id\":\"t1\",\"type\":\""
                + tag + "\",\"props\":" + props
                + "}],\"edges\":[],\"sentries\":[],"
                + "\"caseProps\":{}}";
        return validator().validateProblems("default", key,
                mapper.readTree(content), xml);
    }

    private static boolean hasError(
            List<ValidationProblem> problems, String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && problem.isError());
    }

    @Test
    void srConflictsAndAuditTypeAreErrors() throws Exception {
        // notification + decision on one task (task and
        // decisionTask alike): compiler 422.
        for (String tag : List.of("task", "decisionTask")) {
            var problems = validate(tag,
                    "{\"notificationKey\":\"loanTaskNotification\","
                            + "\"decisionServiceKey\":"
                            + "\"loanDecisionService\"}",
                    "notificationKey=\"loanTaskNotification\" "
                            + "decisionServiceKey="
                            + "\"loanDecisionService\"");
            assertThat(hasError(problems,
                    ProblemIds.CMMN_TASK_REFERENCE_CONFLICT))
                    .as("%s notif+decision: %s", tag, problems)
                    .isTrue();
        }
        // audit + notification / audit + decision.
        for (String[] fixture : List.of(
                new String[] {
                        "{\"auditTask\":\"true\","
                                + "\"auditType\":\"loan\","
                                + "\"notificationKey\":"
                                + "\"loanTaskNotification\"}",
                        "auditTask=\"true\" auditType=\"loan\" "
                                + "notificationKey="
                                + "\"loanTaskNotification\""},
                new String[] {
                        "{\"auditTask\":\"true\","
                                + "\"auditType\":\"loan\","
                                + "\"decisionServiceKey\":"
                                + "\"loanDecisionService\"}",
                        "auditTask=\"true\" auditType=\"loan\" "
                                + "decisionServiceKey="
                                + "\"loanDecisionService\""})) {
            var problems = validate("task", fixture[0],
                    fixture[1]);
            assertThat(hasError(problems,
                    ProblemIds.CMMN_TASK_REFERENCE_CONFLICT))
                    .as("audit conflict: %s", problems).isTrue();
        }
        // Audit without auditType blocks validate (error, not
        // warning), graph sr props and auditTask type alike.
        var auditNoType = validate("task",
                "{\"auditTask\":\"true\"}", "auditTask=\"true\"");
        assertThat(hasError(auditNoType,
                ProblemIds.CMMN_AUDIT_TYPE_MISSING))
                .as("audit no type: %s", auditNoType).isTrue();
        var auditTaskNoType = validate("auditTask", "{}",
                "auditTask=\"true\"");
        assertThat(hasError(auditTaskNoType,
                ProblemIds.CMMN_AUDIT_TYPE_MISSING))
                .as("auditTask no type: %s", auditTaskNoType)
                .isTrue();
        // Blank key names the real fix.
        var blank = validate("task",
                "{\"notificationKey\":\" \"}",
                "notificationKey=\" \"");
        assertThat(hasError(blank,
                ProblemIds.CMMN_TASK_REFERENCE_KEY_BLANK))
                .as("blank: %s", blank).isTrue();
        // Dangling notification/decision in the tenant.
        var ghostNotification = validate("task",
                "{\"notificationKey\":\"missingNotification\"}",
                "notificationKey=\"missingNotification\"");
        assertThat(hasError(ghostNotification, ProblemIds
                .CMMN_NOTIFICATION_REFERENCE_NOT_FOUND))
                .as("ghost notif: %s", ghostNotification).isTrue();
        var ghostDecision = validate("task",
                "{\"decisionServiceKey\":\"missingDecision\"}",
                "decisionServiceKey=\"missingDecision\"");
        assertThat(hasError(ghostDecision, ProblemIds
                .CMMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .as("ghost decision: %s", ghostDecision).isTrue();
    }

    @Test
    void validSrTasksStayValid() throws Exception {
        // Guards: notification seed, audit with type, plain
        // human task — no sr error.
        for (String[] fixture : List.of(
                new String[] {"task",
                        "{\"notificationKey\":"
                                + "\"loanTaskNotification\"}",
                        "notificationKey=\"loanTaskNotification\""},
                new String[] {"task",
                        "{\"auditTask\":\"true\","
                                + "\"auditType\":\"loan\"}",
                        "auditTask=\"true\" auditType=\"loan\""},
                new String[] {"humanTask",
                        "{\"assignee\":\"olivia\"}", ""})) {
            var problems = validate(fixture[0], fixture[1],
                    fixture[2]);
            assertThat(problems.stream()
                    .filter(ValidationProblem::isError).toList())
                    .as("guard %s: %s", fixture[0], problems)
                    .isEmpty();
        }
    }
}
