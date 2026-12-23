package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.cmmn.application.CmmnValidator;
import com.example.spike.dmn.application.DmnRuntimeService;
import com.example.spike.dmn.application.ReferencedDecisionDmnEnsurer;
import com.example.spike.engineshared.api.SrReferenceResolverPort;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression for the model-reference-rules table rows
 * MRR-282..285 (W2-BPMN-REV-IDREF25..28, assurance lane):
 * ensurer must not promote a DMN draft, sr references on BPMN
 * generic task/decisionTask must really run, BPMN graph sr props
 * must agree with the XML, and CMMN processTask fallback must
 * fail closed outside the default tenant. Guards (valid shapes
 * stay valid) sit beside every block (§7.1 both ways).
 */
class ModelReferenceRootFixIdref25262728Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private static String bpmnXml(String inner) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFixProc\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static String srTask(String tag, String attrs) {
        return "<" + tag + " id=\"t1\"><extensionElements>"
                + "<sr:reference " + attrs + "/>"
                + "</extensionElements></" + tag + ">";
    }

    private static String flow(String taskXml) {
        return "<startEvent id=\"start\"/>" + taskXml
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" targetRef=\"end\"/>";
    }

    // ---- IDREF26: compiler rewrite really runs on BPMN ----

    @Test
    void bpmnGenericTaskSrRewritesToServiceTask() {
        String compiled = new ModelTypeTaskCompiler().compile(bpmnXml(flow(
                srTask("task", "notificationKey=\"loanTaskNotification\""))));
        assertThat(compiled).contains("<serviceTask")
                .contains("delegateExpression=\"${notificationTask}\"")
                .doesNotContain("<task ");
    }

    @Test
    void bpmnDecisionTaskSrRewritesToServiceTask() {
        String compiled = new ModelTypeTaskCompiler().compile(bpmnXml(flow(
                srTask("decisionTask",
                        "decisionServiceKey=\"loanDecisionService\""))));
        assertThat(compiled).contains("<serviceTask")
                .contains("delegateExpression=\"${decisionServiceTask}\"")
                .doesNotContain("<task ");
    }

    @Test
    void cmmnDecisionTaskSrStaysGenericTaskGuard() {
        String xml = "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" id=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + "<cmmn:decisionTask id=\"t1\"><cmmn:extensionElements>"
                + "<sr:reference decisionServiceKey=\"loanDecisionService\"/>"
                + "</cmmn:extensionElements></cmmn:decisionTask>"
                + "</cmmn:casePlanModel></cmmn:case></cmmn:definitions>";
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).contains("<cmmn:task")
                .contains("delegateExpression=\"${decisionServiceTask}\"")
                .doesNotContain("serviceTask");
    }

    // ---- IDREF27: BPMN graph sr props vs XML ----

    private List<ValidationProblem> validateBpmnGraph(String graph,
            String xml) throws Exception {
        return new BpmnValidator(new XmlInspector()).validateProblems(
                "default", "rootFixProc", mapper.readTree(graph), xml);
    }

    private static String graph(String reviewType, String props) {
        return "{\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\",\"label\":\"Start\"},"
                + "{\"id\":\"t1\",\"type\":\"" + reviewType
                + "\",\"label\":\"T1\",\"props\":" + props + "},"
                + "{\"id\":\"end\",\"type\":\"endEvent\",\"label\":\"End\"}],"
                + "\"edges\":[{\"id\":\"f1\",\"source\":\"start\",\"target\":\"t1\"},"
                + "{\"id\":\"f2\",\"source\":\"t1\",\"target\":\"end\"}]}";
    }

    @Test
    void bpmnGraphOnlySrIsMismatchError() throws Exception {
        var problems = validateBpmnGraph(
                graph("serviceTask",
                        "{\"notificationKey\":\"loanTaskNotification\"}"),
                bpmnXml(flow("<serviceTask id=\"t1\" "
                        + "flowable:delegateExpression=\"${noop}\"/>")));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_CONTENT_XML_MISMATCH.equals(p.id()));
    }

    @Test
    void bpmnGraphSrOnUserTaskIsUnsupportedError() throws Exception {
        var problems = validateBpmnGraph(
                graph("userTask",
                        "{\"notificationKey\":\"loanTaskNotification\","
                                + "\"assignee\":\"olivia\"}"),
                bpmnXml(flow("<userTask id=\"t1\" "
                        + "flowable:assignee=\"olivia\"/>")));
        assertThat(problems).anyMatch(ValidationProblem::isError);
    }

    @Test
    void bpmnGraphSrMalformedExpressionIsError() throws Exception {
        var problems = validateBpmnGraph(
                graph("serviceTask",
                        "{\"notificationKey\":\"${unclosed\"}"),
                bpmnXml(flow("<serviceTask id=\"t1\" "
                        + "flowable:delegateExpression=\"${noop}\"/>")));
        assertThat(problems).anyMatch(ValidationProblem::isError);
    }

    @Test
    void bpmnGraphAndXmlSrAgreeGuard() throws Exception {
        var problems = validateBpmnGraph(
                graph("serviceTask",
                        "{\"notificationKey\":\"loanTaskNotification\"}"),
                bpmnXml(flow(srTask("serviceTask",
                        "notificationKey=\"loanTaskNotification\""))));
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    // ---- IDREF28: fallback fail-closed outside default ----

    private static String cmmnProcessTaskXml(String attrs) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" id=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + "<cmmn:processTask id=\"t1\" " + attrs + "/>"
                + "</cmmn:casePlanModel></cmmn:case></cmmn:definitions>";
    }

    @Test
    void unqualifiedFallbackFalseIsRecognised() {
        String compiled = new ModelTypeTaskCompiler().compile(
                cmmnProcessTaskXml("flowable:processRef=\"childProc\" "
                        + "fallbackToDefaultTenant=\"false\""));
        assertThat(compiled)
                .doesNotContain("fallbackToDefaultTenant=\"true\"");
    }

    @Test
    void compilerInjectsFallbackOnlyForDefaultTenant() {
        String xml = cmmnProcessTaskXml(
                "flowable:processRef=\"childProc\"");
        assertThat(new ModelTypeTaskCompiler().compile(xml, "default"))
                .contains("fallbackToDefaultTenant=\"true\"");
        assertThat(new ModelTypeTaskCompiler().compile(xml, "tenant-b"))
                .doesNotContain("fallbackToDefaultTenant=\"true\"");
        // Explicit true in a non-default tenant is normalised to
        // fail-closed: the child must resolve in its own tenant.
        String explicit = cmmnProcessTaskXml(
                "flowable:processRef=\"childProc\" "
                        + "flowable:fallbackToDefaultTenant=\"true\"");
        assertThat(new ModelTypeTaskCompiler()
                .compile(explicit, "tenant-b"))
                .doesNotContain("fallbackToDefaultTenant=\"true\"");
        assertThat(new ModelTypeTaskCompiler()
                .compile(explicit, "default"))
                .contains("fallbackToDefaultTenant=\"true\"");
    }

    private CmmnValidator cmmnValidator(boolean processExists) {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.exists(anyString(), anyString(), anyString()))
                .thenReturn(processExists);
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(definitions, null, null,
                        null, null, null, null), new ModelTypeTaskCompiler());
    }

    private List<ValidationProblem> validateCmmn(String tenant,
            boolean processExists) throws Exception {
        String content = "{\"nodes\":[{\"id\":\"t1\","
                + "\"type\":\"processTask\",\"props\":"
                + "{\"processKey\":\"childProc\"}}],"
                + "\"edges\":[],\"sentries\":[],\"caseProps\":{}}";
        return cmmnValidator(processExists).validateProblems(tenant, "c1",
                mapper.readTree(content),
                cmmnProcessTaskXml(
                        "flowable:processRef=\"childProc\" "
                                + "flowable:fallbackToDefaultTenant=\"true\""));
    }

    @Test
    void nonDefaultProcessRefMissingIsError() throws Exception {
        var problems = validateCmmn("tenant-b", false);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND
                        .equals(p.id()));
    }

    @Test
    void defaultProcessRefMissingIsError() throws Exception {
        // IDREF37: ghost processRef error cả tenant default.
        var problems = validateCmmn("default", false);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND
                        .equals(p.id()));
    }

    @Test
    void nonDefaultProcessRefExistsGuard() throws Exception {
        var problems = validateCmmn("tenant-b", true);
        assertThat(problems).noneMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND
                        .equals(p.id()));
    }

    // ---- IDREF25: ensurer expression resolves the real service ----

    @Test
    void ensurerExpressionWithoutVariablesDoesNotEnsureSeed() {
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
                .thenReturn(Optional.of(
                        new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        com.example.spike.engineshared.api.SrReferenceResolverPort resolver =
                mock(com.example.spike.engineshared.api.SrReferenceResolverPort.class);
        var ensurer = new ReferencedDecisionDmnEnsurer(
                Step7cDevAFakes.decisionServiceCatalog(decisions),
                definitions, dmnRuntime, resolver);
        String xml = bpmnXml(flow(srTask("serviceTask",
                "decisionServiceKey=\"${svcKey}\"")));
        ensurer.ensureForXmlTracked("tenant-x", xml);
        verify(dmnRuntime, never()).deployIfAbsentTracked(anyString(),
                anyString());
        verify(dmnRuntime, never()).deploy(anyString(), anyString());
    }

    @Test
    void ensurerExpressionWithVariablesEnsuresResolvedService() {
        DecisionServiceDefinitionRepository decisions =
                mock(DecisionServiceDefinitionRepository.class);
        DecisionServiceDefinitionEntity saved =
                mock(DecisionServiceDefinitionEntity.class);
        when(saved.isDeleted()).thenReturn(false);
        when(saved.getContentJson()).thenReturn(
                "{\"encapsulatedDecisions\":[{\"decisionKey\":\"customDmn\"}]}");
        when(decisions
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(List.of(saved));
        EngineDefinitionReader definitions =
                mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(
                        new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        com.example.spike.engineshared.api.SrReferenceResolverPort resolver =
                mock(com.example.spike.engineshared.api.SrReferenceResolverPort.class);
        when(resolver.resolve(anyString(),
                org.mockito.ArgumentMatchers.any(), anyString()))
                .thenReturn("customService");
        var ensurer = new ReferencedDecisionDmnEnsurer(
                Step7cDevAFakes.decisionServiceCatalog(decisions),
                definitions, dmnRuntime, resolver);
        String xml = bpmnXml(flow(srTask("serviceTask",
                "decisionServiceKey=\"${svcKey}\"")));
        ensurer.ensureForXmlTracked("tenant-x", xml,
                Map.of("svcKey", "customService"));
        verify(dmnRuntime).deployIfAbsentTracked("tenant-x", "customDmn");
        verify(dmnRuntime, never()).deploy(anyString(), anyString());
    }

    @Test
    void ensurerPlainSeedUsesDeployIfAbsentOnly() {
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
                .thenReturn(Optional.of(
                        new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        var ensurer = new ReferencedDecisionDmnEnsurer(
                Step7cDevAFakes.decisionServiceCatalog(decisions),
                definitions, dmnRuntime,
                mock(com.example.spike.engineshared.api.SrReferenceResolverPort.class));
        ensurer.ensureForXmlTracked("tenant-x", bpmnXml(flow(srTask(
                "serviceTask",
                "decisionServiceKey=\"loanDecisionService\""))));
        verify(dmnRuntime).deployIfAbsentTracked("tenant-x", "loanDecision");
        verify(dmnRuntime, never()).deploy(anyString(), anyString());
    }
}
