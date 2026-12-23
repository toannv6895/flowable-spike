package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.bpmn.application.ChoreographyCompiler;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.cmmn.application.CmmnValidator;
import com.example.spike.dmn.application.DmnRuntimeService;
import com.example.spike.dmn.application.ReferencedDecisionDmnEnsurer;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.engineshared.api.SrReferenceResolverPort;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.application.EngineSrReferenceKeyResolver;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import org.flowable.common.engine.api.variable.VariableContainer;
import org.flowable.common.engine.impl.el.ExpressionManager;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * W2-BPMN-REV-IDREF14 (reopened) + 18/19/20/21/22/23/24
 * (probe 2026-12-22, §7.1 validate ⇔ deployable/startable and
 * §7.2 reported ⇔ effect): expression keys #{...} are supported
 * like ${...} but malformed expressions must fail validate with
 * a clear code; sr notification/decision/audit on elements the
 * deploy compiler does not rewrite is a silent no-op and must
 * fail validate; correlationKey outside collaboration/
 * choreography compiles away; the stored-seed check parses
 * decisionKey entries instead of substring-matching content;
 * decision table vs service carries its own conflict code; a
 * CMMN processTask without fallbackToDefaultTenant compiles to
 * the editor shape; the referenced DMN is ensured deployed
 * before the engine start command.
 */
class SrReferenceExpressionElementGateTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static boolean hasError(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && problem.isError());
    }

    private static boolean anyError(
            List<ValidationProblem> problems) {
        return problems.stream().anyMatch(ValidationProblem::isError);
    }

    private BpmnValidator bpmnValidator() {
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
        EngineDefinitionReader definitions =
                mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(java.util.Optional.of(
                        new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        return new BpmnValidator(new XmlInspector(), null, null,
                null, definitions, Step7cDevAFakes.decisionCatalog(decisions),
                Step7cDevAFakes.notificationCatalog(notifications));
    }

    private List<ValidationProblem> validateBpmn(String inner)
            throws Exception {
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/"
                + "BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"idref18\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
        return bpmnValidator().validateProblems("default", "idref18",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private static String bpmnTask(String tag, String srAttrs) {
        return "<startEvent id=\"start\"/><" + tag
                + " id=\"t1\" name=\"T\">"
                + "<extensionElements><sr:reference " + srAttrs
                + "/></extensionElements></" + tag
                + "><endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                + "targetRef=\"end\"/>";
    }

    private CmmnValidator cmmnValidator() {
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

    private List<ValidationProblem> validateCmmn(String tag,
            String props, String srAttrs) throws Exception {
        String key = "idref18Case";
        String xml = "<?xml version=\"1.0\"?>"
                + "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/"
                + "20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" id=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"" + key + "\" name=\"" + key
                + "\"><cmmn:casePlanModel id=\"plan\" "
                + "autoComplete=\"true\">"
                + "<cmmn:planItem id=\"pi_t1\" definitionRef=\"t1\"/>"
                + "<cmmn:" + tag + " id=\"t1\" name=\"T1\">"
                + "<cmmn:extensionElements><sr:reference "
                + srAttrs + "/></cmmn:extensionElements>"
                + "</cmmn:" + tag + ">"
                + "</cmmn:casePlanModel></cmmn:case>"
                + "</cmmn:definitions>";
        String content = "{\"nodes\":[{\"id\":\"t1\",\"type\":\""
                + tag + "\",\"props\":" + props
                + "}],\"edges\":[],\"sentries\":[],\"caseProps\":{}}";
        return cmmnValidator().validateProblems("default", key,
                mapper.readTree(content), xml);
    }

    @Test
    void hashExpressionKeysAreExemptLikeDollar() throws Exception {
        // IDREF14 reopen / IDREF18: #{...} evaluates at runtime,
        // so validate must not block it as a ghost (BPMN + CMMN).
        assertThat(anyError(validateBpmn(bpmnTask("sendTask",
                "notificationKey=\"#{notifKey}\"")))).isFalse();
        assertThat(anyError(validateBpmn(bpmnTask("serviceTask",
                "decisionServiceKey=\"#{decKey}\"")))).isFalse();
        assertThat(anyError(validateBpmn(bpmnTask("sendTask",
                "notificationKey=\"${notifKey}\"")))).isFalse();
        assertThat(anyError(validateCmmn("task",
                "{\"notificationKey\":\"#{notifKey}\"}",
                "notificationKey=\"#{notifKey}\""))).isFalse();
        assertThat(anyError(validateCmmn("task",
                "{\"decisionServiceKey\":\"#{decKey}\"}",
                "decisionServiceKey=\"#{decKey}\""))).isFalse();
    }

    @Test
    void malformedExpressionKeysFailValidate() throws Exception {
        // Unclosed / empty / bad syntax: clear code at validate,
        // not a generic start failure (IDREF18).
        for (String key : List.of("${notifKey", "${}", "${notifKey +}",
                "#{}", "#{notifKey", "#{notifKey +}")) {
            var problems = validateBpmn(bpmnTask("sendTask",
                    "notificationKey=\"" + key + "\""));
            assertThat(hasError(problems, ProblemIds
                    .BPMN_TASK_REFERENCE_EXPRESSION_INVALID))
                    .as("bpmn key %s -> %s", key, problems).isTrue();
            assertThat(hasError(problems, ProblemIds
                    .BPMN_NOTIFICATION_REFERENCE_NOT_FOUND))
                    .as("bpmn key %s not ghost", key).isFalse();
        }
        var decision = validateBpmn(bpmnTask("serviceTask",
                "decisionServiceKey=\"${decKey\""));
        assertThat(hasError(decision, ProblemIds
                .BPMN_TASK_REFERENCE_EXPRESSION_INVALID)).isTrue();
        for (String key : List.of("${notifKey", "#{}", "#{a b}")) {
            var problems = validateCmmn("task",
                    "{\"notificationKey\":\"" + key + "\"}",
                    "notificationKey=\"" + key + "\"");
            assertThat(hasError(problems, ProblemIds
                    .CMMN_TASK_REFERENCE_EXPRESSION_INVALID))
                    .as("cmmn key %s -> %s", key, problems).isTrue();
        }
    }

    @Test
    void srOnUnsupportedElementsFailsValidate() throws Exception {
        // IDREF22 silent no-op: the compiler only rewrites
        // serviceTask/task/decisionTask/businessRuleTask/sendTask.
        for (String tag : List.of("userTask", "scriptTask",
                "manualTask", "receiveTask", "callActivity")) {
            var problems = validateBpmn(bpmnTask(tag,
                    "notificationKey=\"loanTaskNotification\""));
            assertThat(hasError(problems, ProblemIds
                    .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT))
                    .as("bpmn %s -> %s", tag, problems).isTrue();
        }
        // Ghost on an unsupported element names the element, not
        // only the missing key.
        var ghost = validateBpmn(bpmnTask("userTask",
                "notificationKey=\"missingNotification\""));
        assertThat(hasError(ghost, ProblemIds
                .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT)).isTrue();
        var audit = validateBpmn(bpmnTask("userTask",
                "auditTask=\"true\" auditType=\"loan\""));
        assertThat(hasError(audit, ProblemIds
                .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT)).isTrue();
        // Guard: other sr attributes on a user task stay valid.
        assertThat(anyError(validateBpmn(bpmnTask("userTask",
                "formKey=\"someForm\" slaKey=\"someSla\""))))
                .isFalse();
        // Guard: supported elements stay valid.
        assertThat(anyError(validateBpmn(bpmnTask("sendTask",
                "notificationKey=\"loanTaskNotification\""))))
                .isFalse();

        for (String tag : List.of("humanTask", "processTask",
                "caseTask")) {
            var problems = validateCmmn(tag,
                    "{\"assignee\":\"olivia\","
                            + "\"notificationKey\":"
                            + "\"loanTaskNotification\"}",
                    "notificationKey=\"loanTaskNotification\"");
            assertThat(hasError(problems, ProblemIds
                    .CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT))
                    .as("cmmn %s -> %s", tag, problems).isTrue();
            // Graph + XML report the same issue once.
            assertThat(problems.stream().filter(problem ->
                    ProblemIds
                            .CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                            .equals(problem.id())).count())
                    .as("cmmn %s dedupe -> %s", tag, problems)
                    .isEqualTo(1);
        }
        assertThat(anyError(validateCmmn("humanTask",
                "{\"assignee\":\"olivia\"}",
                "formKey=\"someForm\""))).isFalse();
        assertThat(anyError(validateCmmn("task",
                "{\"notificationKey\":\"loanTaskNotification\"}",
                "notificationKey=\"loanTaskNotification\"")))
                .isFalse();
    }

    @Test
    void decisionTableVsServiceHasOwnConflictCode()
            throws Exception {
        // IDREF23: both are decisions; the two-kinds text sends
        // the modeller the wrong way.
        var bpmn = validateBpmn(bpmnTask("businessRuleTask",
                "decisionKey=\"loanDecision\" "
                        + "decisionServiceKey="
                        + "\"loanDecisionService\""));
        assertThat(hasError(bpmn,
                ProblemIds.BPMN_DECISION_REFERENCE_CONFLICT))
                .as("bpmn -> %s", bpmn).isTrue();
        assertThat(hasError(bpmn,
                ProblemIds.BPMN_TASK_REFERENCE_CONFLICT)).isFalse();
        var cmmn = validateCmmn("task",
                "{\"decisionKey\":\"loanDecision\","
                        + "\"decisionServiceKey\":"
                        + "\"loanDecisionService\"}",
                "decisionKey=\"loanDecision\" "
                        + "decisionServiceKey="
                        + "\"loanDecisionService\"");
        assertThat(hasError(cmmn,
                ProblemIds.CMMN_DECISION_REFERENCE_CONFLICT))
                .as("cmmn -> %s", cmmn).isTrue();
        assertThat(hasError(cmmn,
                ProblemIds.CMMN_TASK_REFERENCE_CONFLICT)).isFalse();
        // Guard: notification + decision keeps the two-kinds code.
        var kinds = validateBpmn(bpmnTask("serviceTask",
                "notificationKey=\"loanTaskNotification\" "
                        + "decisionServiceKey="
                        + "\"loanDecisionService\""));
        assertThat(hasError(kinds,
                ProblemIds.BPMN_TASK_REFERENCE_CONFLICT)).isTrue();
    }

    @Test
    void correlationKeyOutsideCollaborationCompilesAway() {
        // IDREF21: strip by whitelist (collaboration/choreography
        // keep), every other parent drops at deploy.
        String ck = "<correlationKey id=\"ck1\">"
                + "<correlationPropertyRef>cp1"
                + "</correlationPropertyRef></correlationKey>";
        String head = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/"
                + "BPMN/20100524/MODEL\" "
                + "targetNamespace=\"http://example.org/army\">";
        String flow = "<startEvent id=\"start\"/>"
                + "<userTask id=\"review\"/>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                + "targetRef=\"review\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"review\" "
                + "targetRef=\"end\"/>";
        for (String inner : List.of(
                "<laneSet id=\"ls1\">" + ck
                        + "<lane id=\"lane1\">"
                        + "<flowNodeRef>review</flowNodeRef></lane>"
                        + "</laneSet>" + flow,
                "<laneSet id=\"ls1\"><lane id=\"lane1\">" + ck
                        + "<flowNodeRef>review</flowNodeRef></lane>"
                        + "</laneSet>" + flow,
                flow.replace("<userTask id=\"review\"/>",
                        "<userTask id=\"review\">" + ck
                                + "</userTask>"),
                flow.replace("<userTask id=\"review\"/>",
                        "<exclusiveGateway id=\"review\">" + ck
                                + "</exclusiveGateway>"),
                flow.replace("<userTask id=\"review\"/>",
                        "<serviceTask id=\"review\">" + ck
                                + "</serviceTask>"))) {
            String xml = head + "<process id=\"idref21\" "
                    + "isExecutable=\"true\">" + inner
                    + "</process></definitions>";
            assertThat(new ChoreographyCompiler()
                    .compile(xml, "idref21", null))
                    .as("inner %s", inner)
                    .doesNotContain("correlationKey");
        }
        // Guards: collaboration keeps its correlationKey.
        String collaboration = head + "<collaboration id=\"c1\">"
                + ck + "</collaboration>"
                + "<process id=\"idref21\" isExecutable=\"true\">"
                + flow + "</process></definitions>";
        assertThat(new ChoreographyCompiler()
                .compile(collaboration, "idref21", null))
                .contains("correlationKey");
    }

    @Test
    void storedSeedDecisionKeyIsParsedNotSubstring()
            throws Exception {
        // IDREF20: seed edited to another DMN, content still
        // mentions "loanDecision" as a mapping source: resolvable
        // in a tenant without the loanDecision DMN.
        DecisionServiceDefinitionRepository decisions =
                mock(DecisionServiceDefinitionRepository.class);
        String edited = "{\"key\":\"loanDecisionService\","
                + "\"outputDecisions\":[{\"decisionKey\":"
                + "\"otherDecision\",\"inputMappings\":[{\"source\":"
                + "\"loanDecision\",\"target\":\"legacyFlag\"}]}]}";
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(new DecisionServiceDefinitionEntity(
                        "id-seed", "default", "loanDecisionService",
                        "Edited", 2, edited,
                        java.time.Instant.now())));
        assertThat(Step7cDevAFakes.decisionCatalog(decisions).resolvable(
                "default", "loanDecisionService",
                com.example.spike.engineshared.api.ReferenceCatalogPort.Kind.DECISION_SERVICE,
                com.example.spike.engineshared.api.ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING,
                false))
                .isTrue();
        // Untouched seed still pointing at the missing DMN: not
        // resolvable.
        String untouched = "{\"key\":\"loanDecisionService\","
                + "\"outputDecisions\":[{\"decisionKey\":"
                + "\"loanDecision\"}]}";
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(new DecisionServiceDefinitionEntity(
                        "id-seed", "default", "loanDecisionService",
                        "Seed", 2, untouched,
                        java.time.Instant.now())));
        assertThat(Step7cDevAFakes.decisionCatalog(decisions).resolvable(
                "default", "loanDecisionService",
                com.example.spike.engineshared.api.ReferenceCatalogPort.Kind.DECISION_SERVICE,
                com.example.spike.engineshared.api.ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING,
                false))
                .isFalse();
    }

    @Test
    void processTaskWithoutFallbackCompilesToEditorShape() {
        // IDREF24: editor always writes fallbackToDefaultTenant;
        // XML-only processTask without it failed case start when
        // the child process lives in the blank tenant.
        String xml = "<?xml version=\"1.0\"?>"
                + "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/"
                + "20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "id=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel "
                + "id=\"plan\">"
                + "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + "<cmmn:processTask id=\"t1\" "
                + "flowable:processRef=\"childProc\"/>"
                + "</cmmn:casePlanModel></cmmn:case>"
                + "</cmmn:definitions>";
        assertThat(new ModelTypeTaskCompiler().compile(xml))
                .contains("fallbackToDefaultTenant=\"true\"");
        // Explicit false is the modeller's choice: kept.
        String explicit = xml.replace(
                "flowable:processRef=\"childProc\"",
                "flowable:processRef=\"childProc\" "
                        + "flowable:fallbackToDefaultTenant=\"false\"");
        assertThat(new ModelTypeTaskCompiler().compile(explicit))
                .contains("fallbackToDefaultTenant=\"false\"")
                .doesNotContain("fallbackToDefaultTenant=\"true\"");
    }

    @Test
    void referencedSeedDmnEnsuredDeployedBeforeStart() {
        // IDREF19/25: seed service + DMN definition present but
        // not deployed in a non-default tenant: ensure
        // deploy-if-absent before the engine command (ERR-003),
        // never a draft-promoting deploy.
        DecisionServiceDefinitionRepository decisions =
                mock(DecisionServiceDefinitionRepository.class);
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of());
        EngineDefinitionReader definitions =
                mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(java.util.Optional.of(
                        new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        var ensurer = new ReferencedDecisionDmnEnsurer(
                Step7cDevAFakes.decisionServiceCatalog(decisions),
                definitions, dmnRuntime,
                mock(com.example.spike.engineshared.api.SrReferenceResolverPort.class));
        String xml = "<definitions><process id=\"p1\">"
                + "<serviceTask id=\"t1\"><extensionElements>"
                + "<sr:reference "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "decisionServiceKey=\"loanDecisionService\"/>"
                + "</extensionElements></serviceTask>"
                + "</process></definitions>";
        ensurer.ensureForXmlTracked("tenant-x", xml);
        verify(dmnRuntime).deployIfAbsentTracked("tenant-x", "loanDecision");
        // No DMN definition in the tenant: nothing to ensure,
        // validator already blocks the seed reference there.
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(java.util.Optional.empty());
        ensurer.ensureForXmlTracked("tenant-y", xml);
        verify(dmnRuntime, org.mockito.Mockito.never())
                .deployIfAbsentTracked("tenant-y", "loanDecision");
    }

    @Test
    void resolverEvaluatesAndFailsClearly() {
        // IDREF18 permanent resolver regression: plain key as-is,
        // ${}/#{} evaluated, blank/missing/non-text clear error
        // naming the reference (never a generic engine failure).
        ProcessEngineConfigurationImpl configuration =
                mock(ProcessEngineConfigurationImpl.class);
        ExpressionManager expressions = mock(ExpressionManager.class);
        when(configuration.getExpressionManager())
                .thenReturn(expressions);
        VariableContainer scope = mock(VariableContainer.class);
        var resolver = new EngineSrReferenceKeyResolver(configuration);
        assertThat(resolver.resolve("plainKey", scope,
                "Notification key")).isEqualTo("plainKey");

        org.flowable.common.engine.api.delegate.Expression ok =
                mock(org.flowable.common.engine.api.delegate
                        .Expression.class);
        when(ok.getValue(scope)).thenReturn(" loanTaskNotification ");
        when(expressions.createExpression("${notifKey}"))
                .thenReturn(ok);
        when(expressions.createExpression("#{notifKey}"))
                .thenReturn(ok);
        assertThat(resolver.resolve("${notifKey}", scope,
                "Notification key"))
                .isEqualTo("loanTaskNotification");
        assertThat(resolver.resolve("#{notifKey}", scope,
                "Notification key"))
                .isEqualTo("loanTaskNotification");

        org.flowable.common.engine.api.delegate.Expression blank =
                mock(org.flowable.common.engine.api.delegate
                        .Expression.class);
        when(blank.getValue(scope)).thenReturn("  ");
        when(expressions.createExpression("${blankKey}"))
                .thenReturn(blank);
        assertThatThrownBy(() -> resolver.resolve("${blankKey}",
                scope, "Notification key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Notification key")
                .hasMessageContaining("${blankKey}");

        org.flowable.common.engine.api.delegate.Expression missing =
                mock(org.flowable.common.engine.api.delegate
                        .Expression.class);
        when(missing.getValue(scope)).thenThrow(
                new RuntimeException("unknown property"));
        when(expressions.createExpression("${missingVar}"))
                .thenReturn(missing);
        assertThatThrownBy(() -> resolver.resolve("${missingVar}",
                scope, "Decision service key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Decision service key")
                .hasMessageContaining("${missingVar}")
                .hasMessageContaining("could not be evaluated");

        org.flowable.common.engine.api.delegate.Expression number =
                mock(org.flowable.common.engine.api.delegate
                        .Expression.class);
        when(number.getValue(scope)).thenReturn(42);
        when(expressions.createExpression("${numberKey}"))
                .thenReturn(number);
        assertThatThrownBy(() -> resolver.resolve("${numberKey}",
                scope, "Notification key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Notification key");
    }
}
