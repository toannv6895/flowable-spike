package com.example.spike.engineshared.application;

import com.example.spike.dmn.application.DmnDeployValidationGuard;

import com.example.spike.engineshared.api.EngineDefinitionReader;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.cmmn.application.CmmnValidator;
import com.example.spike.dmn.application.DmnDecisionServiceCompiler;
import com.example.spike.dmn.application.DmnRuntimeService;
import com.example.spike.dmn.application.ReferencedDecisionDmnEnsurer;
import com.example.spike.engineshared.api.SrReferenceResolverPort;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import org.flowable.dmn.api.DmnDecisionQuery;
import org.flowable.dmn.api.DmnDecisionService;
import org.flowable.dmn.api.DmnDeployment;
import org.flowable.dmn.api.DmnDeploymentBuilder;
import org.flowable.dmn.api.DmnRepositoryService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression MRR-331..335 (IDREF59-63 major
 * assurance): scanner attribute namespace chặt, cross-conflict
 * delegate wrong-model, khoá tenant bao DMN
 * deploy/evaluate/decision-service, ensurer không promote
 * table delegate, DI exact namespace.
 */
class ModelReferenceRootFixIdref5960616263Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private static String bpmnXml(String inner) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:evil=\"http://evil/DI\" "
                + "xmlns:evil2=\"http://evil/DC\" "
                + "xmlns:lookdi=\"http://vendor/BPMN/20100524/DI-x\" "
                + "xmlns:bpmndi=\"http://www.omg.org/spec/BPMN/20100524/DI\" "
                + "xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFix7Proc\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static String flow(String taskXml) {
        return "<startEvent id=\"start\"/>" + taskXml
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" targetRef=\"end\"/>";
    }

    private static String cmmnXml(String inner) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "xmlns:aaa=\"http://example.org/vendor\" "
                + "xmlns:evil=\"http://evil/DI\" "
                + "xmlns:cmmndi=\"http://www.omg.org/spec/CMMN/20151109/CMMNDI\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + inner + "</cmmn:casePlanModel></cmmn:case>"
                + "</cmmn:definitions>";
    }

    private static String srRef(String attrs) {
        return "<extensionElements><sr:reference " + attrs
                + "/></extensionElements>";
    }

    private static String cmmnSrRef(String attrs) {
        return "<cmmn:extensionElements><sr:reference " + attrs
                + "/></cmmn:extensionElements>";
    }

    private static String dmnField(String key, boolean cmmn) {
        String p = cmmn ? "cmmn:" : "";
        return "<" + p + "extensionElements><flowable:field "
                + "name=\"decisionTableReferenceKey\">"
                + "<flowable:string>" + key + "</flowable:string>"
                + "</flowable:field></" + p + "extensionElements>";
    }

    private BpmnValidator bpmnValidator() {
        EngineDefinitionReader definitions =
                mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenAnswer(inv -> "loanDecision".equals(
                        inv.getArgument(2))
                        ? Optional.of(new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null))
                        : Optional.empty());
        return new BpmnValidator(new XmlInspector(), null, null,
                null, definitions);
    }

    private List<ValidationProblem> validateBpmnXmlOnly(String xml)
            throws Exception {
        return bpmnValidator().validateProblems("default", "rootFix7Proc",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private CmmnValidator cmmnValidator() {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.exists(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> "childProc".equals(
                        inv.getArgument(2))
                        || "loanDecision".equals(inv.getArgument(2)));
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(definitions, null, null,
                        null, null, null, null), new ModelTypeTaskCompiler());
    }

    private List<ValidationProblem> validateCmmnXmlOnly(String xml)
            throws Exception {
        return cmmnValidator().validateProblems("default", "c1",
                mapper.readTree("{\"nodes\":[],\"edges\":[],"
                        + "\"sentries\":[],\"caseProps\":{}}"), xml);
    }

    private ReferencedDecisionDmnEnsurer ensurer(
            DmnRuntimeService dmnRuntime) {
        var decisions = mock(com.example.spike.decisionservice
                .infrastructure.persistence
                .DecisionServiceDefinitionRepository.class);
        var definitions = mock(EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        return new ReferencedDecisionDmnEnsurer(
                Step7cDevAFakes.decisionServiceCatalog(decisions),
                definitions, dmnRuntime,
                mock(com.example.spike.engineshared.api.SrReferenceResolverPort.class));
    }

    // ---------- IDREF59 / MRR-331: scanner attr namespace ----------

    @Test
    void planItemVendorDefinitionRefNotFirstWinsBothOrders() {
        var inspector = new XmlInspector();
        for (String planItem : List.of(
                "<cmmn:planItem id=\"pi1\" "
                        + "aaa:definitionRef=\"ghostDef\" "
                        + "definitionRef=\"t1\"/>",
                "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\" "
                        + "aaa:definitionRef=\"ghostDef\"/>")) {
            String xml = cmmnXml(planItem
                    + "<cmmn:humanTask id=\"t1\"/>");
            assertThat(inspector.cmmnPlanItemRefs(xml))
                    .singleElement()
                    .satisfies(ref -> assertThat(
                            ref.definitionRef()).isEqualTo("t1"));
        }
        // Ngược lại: governing thật là ghost, vendor valid
        // đứng trước không được che — validate phải phán ghost.
        String xml = cmmnXml("<cmmn:planItem id=\"pi1\" "
                + "aaa:definitionRef=\"t1\" "
                + "definitionRef=\"ghostDef\"/>"
                + "<cmmn:humanTask id=\"t1\"/>");
        assertThat(inspector.cmmnPlanItemRefs(xml)).singleElement()
                .satisfies(ref -> assertThat(ref.definitionRef())
                        .isEqualTo("ghostDef"));
    }

    @Test
    void criterionVendorSentryRefNotFirstWins() {
        var inspector = new XmlInspector();
        String xml = cmmnXml(
                "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\">"
                + "<cmmn:entryCriterion id=\"ec1\" "
                + "aaa:sentryRef=\"ghostSentry\" "
                + "sentryRef=\"s1\"/>"
                + "</cmmn:planItem>"
                + "<cmmn:humanTask id=\"t1\"/>"
                + "<cmmn:sentry id=\"s1\"/>");
        assertThat(inspector.cmmnCriterionRefs(xml)).singleElement()
                .satisfies(ref -> assertThat(ref.sentryRef())
                        .isEqualTo("s1"));
    }

    @Test
    void sentryVendorSourceRefAndIdNotFirstWins() {
        var inspector = new XmlInspector();
        String xml = cmmnXml(
                "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + "<cmmn:humanTask id=\"t1\"/>"
                + "<cmmn:sentry aaa:id=\"ghostSentry\" id=\"s1\">"
                + "<cmmn:planItemOnPart id=\"on1\" "
                + "aaa:sourceRef=\"ghostItem\" "
                + "sourceRef=\"pi1\"/>"
                + "</cmmn:sentry>");
        assertThat(inspector.cmmnSentries(xml)).singleElement()
                .satisfies(sentry -> {
                    assertThat(sentry.id()).isEqualTo("s1");
                    assertThat(sentry.rawSourceRefs())
                            .containsExactly("pi1");
                    assertThat(sentry.sources())
                            .containsExactly("t1");
                });
    }

    @Test
    void definitionVendorIdNotFirstWins() {
        var inspector = new XmlInspector();
        String xml = cmmnXml(
                "<cmmn:humanTask aaa:id=\"ghostStep\" id=\"t1\"/>");
        assertThat(inspector.cmmnPlanItemDefinitions(xml))
                .containsKey("t1").doesNotContainKey("ghostStep");
        assertThat(inspector.elementIds(xml))
                .contains("t1").doesNotContain("ghostStep");
    }

    @Test
    void vendorOnlyDefinitionRefIsMissingGuard() {
        var inspector = new XmlInspector();
        String xml = cmmnXml(
                "<cmmn:planItem id=\"pi1\" "
                        + "aaa:definitionRef=\"t1\"/>"
                        + "<cmmn:humanTask id=\"t1\"/>");
        assertThat(inspector.cmmnPlanItemRefs(xml)).singleElement()
                .satisfies(ref -> assertThat(ref.definitionRef())
                        .isNull());
    }

    @Test
    void compilerStripsVendorIdAndSentryRefDual() {
        String xml = cmmnXml(
                "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\">"
                + "<cmmn:entryCriterion id=\"ec1\" "
                + "aaa:sentryRef=\"ghostSentry\" "
                + "sentryRef=\"s1\"/>"
                + "</cmmn:planItem>"
                + "<cmmn:humanTask aaa:id=\"ghostStep\" "
                + "id=\"t1\"/>"
                + "<cmmn:sentry id=\"s1\"/>");
        String compiled = new ModelTypeTaskCompiler()
                .compile(xml, "default");
        assertThat(compiled).doesNotContain("ghostSentry")
                .doesNotContain("ghostStep")
                .doesNotContain("aaa:sentryRef")
                .doesNotContain("aaa:id")
                .contains("sentryRef=\"s1\"").contains("id=\"t1\"");
    }

    @Test
    void flowableTypeAndSrSentrySourceGuard() {
        var inspector = new XmlInspector();
        String xml = cmmnXml(
                "<cmmn:task id=\"t1\" flowable:type=\"java\"/>"
                + "<cmmn:sentry id=\"s1\">"
                + "<cmmn:extensionElements>"
                + "<sr:reference sentrySourceId=\"t1\" "
                + "sentryTargetId=\"t1\"/>"
                + "</cmmn:extensionElements></cmmn:sentry>");
        assertThat(inspector.cmmnPlanItemDefinitions(xml).get("t1")
                .type()).isEqualTo("servicetask");
        assertThat(inspector.cmmnSentries(xml)).singleElement()
                .satisfies(sentry -> assertThat(sentry.sources())
                        .containsExactly("t1"));
    }

    // ---------- IDREF60 / MRR-332: delegate wrong-model conflict ----------

    @Test
    void bpmnDecisionDelegateCrossConflictBlocksValidate()
            throws Exception {
        String xml = bpmnXml(flow("<decisionTask id=\"t1\" "
                + "implementation=\"otherDecision\">"
                + "<extensionElements>"
                + "<flowable:field "
                + "name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field>"
                + "<sr:reference notificationKey=\"welcome\"/>"
                + "</extensionElements></decisionTask>"));
        assertThat(validateBpmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml)).isInstanceOf(EngineException.class);
    }

    @Test
    void cmmnBusinessDelegateCrossConflictBlocksValidate()
            throws Exception {
        String xml = cmmnXml("<cmmn:planItem id=\"pi1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:businessRuleTask id=\"t1\" "
                + "implementation=\"otherDecision\">"
                + "<cmmn:extensionElements>"
                + "<flowable:field "
                + "name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field>"
                + "<sr:reference auditTask=\"true\" "
                + "auditType=\"review\"/>"
                + "</cmmn:extensionElements>"
                + "</cmmn:businessRuleTask>");
        assertThat(validateCmmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml, "default"))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void cmmnServiceDmnDelegateCrossConflictBlocksValidate()
            throws Exception {
        String xml = cmmnXml("<cmmn:planItem id=\"pi1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:serviceTask id=\"t1\" flowable:type=\"dmn\" "
                + "implementation=\"otherDecision\">"
                + "<cmmn:extensionElements>"
                + "<flowable:field "
                + "name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field>"
                + "<sr:reference "
                + "decisionServiceKey=\"loanDecisionService\"/>"
                + "</cmmn:extensionElements></cmmn:serviceTask>");
        assertThat(validateCmmnXmlOnly(xml)).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
    }

    @Test
    void delegateWrongModelNoConflictGuard() throws Exception {
        String bpmn = bpmnXml(flow("<decisionTask id=\"t1\" "
                + "implementation=\"loanDecision\">"
                + srRef("notificationKey=\"welcome\"")
                + "</decisionTask>"));
        assertThat(validateBpmnXmlOnly(bpmn))
                .noneMatch(p -> p.isError()
                        && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                                .equals(p.id()));
        assertThat(new ModelTypeTaskCompiler().compile(bpmn))
                .contains("notificationTask");
        // Cùng giá trị chéo tên: không conflict.
        String sameValue = bpmnXml(flow("<decisionTask id=\"t1\" "
                + "implementation=\"loanDecision\">"
                + "<extensionElements>"
                + "<flowable:field "
                + "name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field>"
                + "<sr:reference notificationKey=\"welcome\"/>"
                + "</extensionElements></decisionTask>"));
        assertThat(validateBpmnXmlOnly(sameValue))
                .noneMatch(p -> p.isError()
                        && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                                .equals(p.id()));
    }

    // ---------- IDREF62 / MRR-334: ensurer delegate ----------

    @Test
    void ensurerDoesNotPromoteTableOnDelegateTask() {
        for (String attrs : List.of(
                "notificationKey=\"welcome\"",
                "decisionServiceKey=\"otherService\"",
                "auditTask=\"true\" auditType=\"review\"")) {
            DmnRuntimeService dmnRuntime =
                    mock(DmnRuntimeService.class);
            String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                    + "implementation=\"loanDecision\">"
                    + srRef(attrs) + "</businessRuleTask>"));
            ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
            verify(dmnRuntime, never())
                    .deployIfAbsentTracked(anyString(), anyString());
        }
        // CMMN decisionTask + decisionService: bảng không promote.
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        String cmmn = cmmnXml("<cmmn:planItem id=\"pi1\" "
                + "definitionRef=\"t1\"/>"
                + "<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\">"
                + cmmnSrRef("decisionServiceKey=\"otherService\"")
                + "</cmmn:decisionTask>");
        ensurer(dmnRuntime).ensureForXmlTracked("default", cmmn);
        verify(dmnRuntime, never())
                .deployIfAbsentTracked(anyString(), anyString());
    }

    @Test
    void ensurerStillPromotesPlainTableGuard() {
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        when(dmnRuntime.deployIfAbsentTracked(anyString(),
                anyString())).thenReturn(
                        new DmnRuntimeService.TrackedDeploy(
                                new DmnRuntimeService.DeployResult(
                                        "dep-1", "loanDecision", 1),
                                List.of("dep-1")));
        String xml = bpmnXml(flow("<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\"/>"));
        assertThat(ensurer(dmnRuntime)
                .ensureForXmlTracked("default", xml))
                .containsExactly("dep-1");
        verify(dmnRuntime).deployIfAbsentTracked("default",
                "loanDecision");
    }

    // ---------- IDREF63 / MRR-335: DI exact namespace ----------

    @Test
    void lookalikeDiDcStrippedFromDeployCopy() {
        String xml = bpmnXml(flow("<userTask id=\"t1\"/>")
                + "<evil:thing id=\"evilDi\"/>"
                + "<evil2:thing id=\"evilDc\"/>"
                + "<lookdi:thing id=\"lookDi\"/>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).doesNotContain("evilDi")
                .doesNotContain("evilDc").doesNotContain("lookDi")
                .contains("userTask");
        String cmmn = cmmnXml("<cmmn:humanTask id=\"t1\"/>"
                + "<evil:thing id=\"evilCmmnDi\"/>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default"))
                .doesNotContain("evilCmmnDi").contains("humanTask");
    }

    @Test
    void realDiKeptAndExtensionMetadataGuard() {
        // MRR-338 / IDREF65: DI dung cho la con cua definitions
        // (ban cu dat trong process/casePlanModel la placement
        // sai engine XSD choi, nay bi strip o class 566465).
        String xml = bpmnXml(flow("<userTask id=\"t1\">"
                + "<extensionElements><evil:thing id=\"metaDi\"/>"
                + "</extensionElements></userTask>"))
                .replace("</definitions>",
                        "<bpmndi:BPMNDiagram id=\"diagram\">"
                        + "<bpmndi:BPMNPlane id=\"plane\">"
                        + "<bpmndi:BPMNShape id=\"shape\" "
                        + "bpmnElement=\"t1\">"
                        + "<dc:Bounds x=\"1\" y=\"2\" width=\"3\" "
                        + "height=\"4\"/>"
                        + "</bpmndi:BPMNShape></bpmndi:BPMNPlane>"
                        + "</bpmndi:BPMNDiagram></definitions>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled).contains("BPMNDiagram")
                .contains("Bounds").contains("metaDi");
        String cmmn = cmmnXml("<cmmn:humanTask id=\"t1\"/>")
                .replace("</cmmn:definitions>",
                        "<cmmndi:CMMNDI><cmmndi:CMMNDiagram "
                        + "id=\"cmmnDiagram\"/></cmmndi:CMMNDI>"
                        + "</cmmn:definitions>");
        assertThat(new ModelTypeTaskCompiler()
                .compile(cmmn, "default")).contains("CMMNDiagram");
    }

    // ---------- IDREF61 / MRR-333: khoá tenant bao DMN ----------

    private DmnRuntimeService dmnService(
            DmnRepositoryService repository,
            ModelingDefinitionService definitions) {
        String xml = "<definitions "
                + "xmlns=\"http://www.omg.org/spec/DMN/20151101/dmn\" "
                + "id=\"Defs\" name=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<decision id=\"loanDecision\" name=\"Loan\"/>"
                + "</definitions>";
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenReturn(new EngineDefinition(
                        "dmn", "loanDecision", "Loan", 1, "default",
                        null, xml, Instant.now()));
        DmnDeployValidationGuard validation =
                mock(DmnDeployValidationGuard.class);
        when(validation.requireDeployable(anyString(), any()))
                .thenReturn(List.of());
        DmnDecisionQuery query = mock(DmnDecisionQuery.class);
        when(repository.createDecisionQuery()).thenReturn(query);
        when(query.decisionKey(anyString())).thenReturn(query);
        when(query.deploymentId(anyString())).thenReturn(query);
        when(query.latestVersion()).thenReturn(query);
        when(query.decisionWithoutTenantId()).thenReturn(query);
        when(query.decisionTenantId(anyString())).thenReturn(query);
        when(query.singleResult()).thenReturn(null);
        return new DmnRuntimeService(definitions, validation,
                repository, mock(DmnDecisionService.class),
                new DmnDecisionServiceCompiler());
    }

    @Test
    void dmnExplicitDeployWaitsTenantLock() throws Exception {
        DmnRepositoryService repository =
                mock(DmnRepositoryService.class);
        DmnDeploymentBuilder builder =
                mock(DmnDeploymentBuilder.class);
        when(repository.createDeployment()).thenReturn(builder);
        when(builder.name(anyString())).thenReturn(builder);
        when(builder.addString(anyString(), anyString()))
                .thenReturn(builder);
        when(builder.tenantId(anyString())).thenReturn(builder);
        AtomicInteger calls = new AtomicInteger();
        when(builder.deploy()).thenAnswer(inv -> {
            DmnDeployment deployment = mock(DmnDeployment.class);
            when(deployment.getId()).thenReturn(
                    "dep-" + calls.incrementAndGet());
            return deployment;
        });
        var dmn = dmnService(repository,
                mock(ModelingDefinitionService.class));
        var ensurer = ensurer(mock(DmnRuntimeService.class));
        AtomicBoolean done = new AtomicBoolean(false);
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread deployThread;
        try (var ignored = ensurer.acquireTenantLock("default")) {
            deployThread = new Thread(() -> {
                try {
                    dmn.deploy("default", "loanDecision");
                } catch (Throwable e) {
                    error.set(e);
                } finally {
                    done.set(true);
                }
            });
            deployThread.start();
            Thread.sleep(400);
            // Deploy explicit không được chạy trong lúc start
            // cùng tenant đang giữ khoá (rollback của start có
            // thể xoá promotion deploy vừa báo thành công).
            assertThat(done.get()).isFalse();
        }
        deployThread.join(10000);
        assertThat(deployThread.isAlive()).isFalse();
        assertThat(done.get()).isTrue();
        // deployed==null mock nên deploy ném sau khi vào khoá;
        // điểm chứng minh là nó chỉ chạy sau khi khoá nhả.
        assertThat(error.get()).isInstanceOf(EngineException.class);
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void dmnEvaluateWaitsTenantLock() throws Exception {
        DmnRepositoryService repository =
                mock(DmnRepositoryService.class);
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        CountDownLatch entered = new CountDownLatch(1);
        var dmn = dmnService(repository, definitions);
        // getRequired là bước đầu của evaluate: nếu evaluate
        // không trong khoá, latch chạm ngay khi khoá đang giữ.
        when(definitions.getRequired(anyString(), anyString(),
                anyString())).thenAnswer(inv -> {
                    entered.countDown();
                    throw new EngineException("EVALUATE_FAILED",
                            422, "stop after entry");
                });
        var ensurer = ensurer(mock(DmnRuntimeService.class));
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread evaluateThread;
        try (var ignored = ensurer.acquireTenantLock("default")) {
            evaluateThread = new Thread(() -> {
                try {
                    dmn.evaluate("default", "loanDecision",
                            Map.of());
                } catch (Throwable e) {
                    error.set(e);
                }
            });
            evaluateThread.start();
            assertThat(entered.await(400, TimeUnit.MILLISECONDS))
                    .isFalse();
        }
        evaluateThread.join(10000);
        assertThat(evaluateThread.isAlive()).isFalse();
        assertThat(entered.getCount()).isZero();
        assertThat(error.get()).isInstanceOf(EngineException.class);
    }

    @Test
    void tenantLockReentrantGuard() throws Exception {
        var ensurer = ensurer(mock(DmnRuntimeService.class));
        try (var outer = ensurer.acquireTenantLock("default");
                var inner = ensurer.acquireTenantLock("default")) {
            assertThat(outer).isNotNull();
            assertThat(inner).isNotNull();
        }
        // Tenant khác không bị chặn bởi khoá default đã nhả.
        try (var other = ensurer.acquireTenantLock("tenant-b")) {
            assertThat(other).isNotNull();
        }
    }
}
