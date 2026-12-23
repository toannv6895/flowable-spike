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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.notification.api.SrReference;
import org.flowable.dmn.api.DmnDecision;
import org.flowable.dmn.api.DmnDecisionQuery;
import org.flowable.dmn.api.DmnDecisionService;
import org.flowable.dmn.api.DmnDeployment;
import org.flowable.dmn.api.DmnDeploymentBuilder;
import org.flowable.dmn.api.DmnRepositoryService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression MRR-307..314 (W2-BPMN-REV-IDREF41/42/43/48
 * major assurance + REG-RUNTIME2/IDREF35 reopen, 44/45/47 minor
 * assurance; 46 frontend vitest riêng): businessRuleTask editor
 * shape compiler rewrite sang serviceTask type=dmn chạy thật,
 * ensurer governing decisionRef/implementation-only, attr hai
 * dạng conflict, attr-only rewrite attr→field, governing+explicit
 * unreadable fail-closed, runtime sr trùng attr conflict, element
 * vendor namespace là metadata.
 */
class ModelReferenceRootFixIdref4142434445464748Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private static String bpmnXml(String inner) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFix4Proc\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static String flow(String taskXml) {
        return "<startEvent id=\"start\"/>" + taskXml
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" targetRef=\"end\"/>";
    }

    private static String bpmnGraph(String type, String props) {
        return "{\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\",\"label\":\"Start\"},"
                + "{\"id\":\"t1\",\"type\":\"" + type
                + "\",\"label\":\"T1\",\"props\":" + props + "},"
                + "{\"id\":\"end\",\"type\":\"endEvent\",\"label\":\"End\"}],"
                + "\"edges\":[{\"id\":\"f1\",\"source\":\"start\",\"target\":\"t1\"},"
                + "{\"id\":\"f2\",\"source\":\"t1\",\"target\":\"end\"}]}";
    }

    /** Validator có directory: loanDecision tồn tại, ghost không. */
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

    private List<ValidationProblem> validateBpmn(String graph,
            String xml) throws Exception {
        return bpmnValidator().validateProblems("default", "rootFix4Proc",
                mapper.readTree(graph), xml);
    }

    private List<ValidationProblem> validateBpmnXmlOnly(String xml)
            throws Exception {
        return bpmnValidator().validateProblems("default", "rootFix4Proc",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private static String cmmnXml(String inner) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "xmlns:vendor=\"http://example.org/vendor\" "
                + "id=\"Defs\" targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + inner + "</cmmn:casePlanModel></cmmn:case>"
                + "</cmmn:definitions>";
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

    // ---------- IDREF41: businessRuleTask editor shape ----------

    @Test
    void businessEditorShapeCompilesToDmnServiceTask() {
        String task = "<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\">"
                + "<extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</extensionElements></businessRuleTask>";
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task)));
        assertThat(compiled).contains("<serviceTask")
                .contains("type=\"dmn\"")
                .contains("decisionTableReferenceKey")
                .contains(">loanDecision<")
                .doesNotContain("businessRuleTask")
                .doesNotContain("implementation=");
    }

    @Test
    void businessEditorShapeValidatesWithoutEngineWarning()
            throws Exception {
        var problems = validateBpmn(
                bpmnGraph("businessRuleTask",
                        "{\"decisionKey\":\"loanDecision\"}"),
                bpmnXml(flow("<businessRuleTask id=\"t1\" "
                        + "implementation=\"loanDecision\">"
                        + "<extensionElements>"
                        + "<sr:reference decisionKey=\"loanDecision\"/>"
                        + "</extensionElements>"
                        + "</businessRuleTask>")));
        assertThat(problems).noneMatch(ValidationProblem::isError)
                .noneMatch(p -> ProblemIds.BPMN_ENGINE_NOT_SUPPORTED
                        .equals(p.id()));
    }

    @Test
    void businessImplementationOnlyCompilesToDmn() {
        String compiled = new ModelTypeTaskCompiler().compile(
                bpmnXml(flow("<businessRuleTask id=\"t1\" "
                        + "implementation=\"loanDecision\"/>")));
        assertThat(compiled).contains("<serviceTask")
                .contains(">loanDecision<")
                .doesNotContain("businessRuleTask");
    }

    @Test
    void businessSrOnlyCompilesToDmn() {
        String task = "<businessRuleTask id=\"t1\">"
                + "<extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</extensionElements></businessRuleTask>";
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task)));
        assertThat(compiled).contains("<serviceTask")
                .contains(">loanDecision<");
    }

    @Test
    void businessGhostDecisionStillBlocked() throws Exception {
        var problems = validateBpmnXmlOnly(bpmnXml(flow(
                "<businessRuleTask id=\"t1\" "
                        + "implementation=\"ghostDecision\"/>")));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND
                        .equals(p.id()));
    }

    // ---------- IDREF48: attr-only type=dmn ----------

    @Test
    void attrOnlyDmnCompilesAttrToField() {
        String task = "<serviceTask id=\"t1\" flowable:type=\"dmn\" "
                + "flowable:decisionTableReferenceKey=\"loanDecision\"/>";
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task)));
        assertThat(compiled)
                .contains("name=\"decisionTableReferenceKey\"")
                .contains(">loanDecision<");
    }

    @Test
    void attrOnlyDmnWithSrValidatesClean() throws Exception {
        String task = "<serviceTask id=\"t1\" flowable:type=\"dmn\" "
                + "decisionTableReferenceKey=\"loanDecision\">"
                + "<extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</extensionElements></serviceTask>";
        var problems = validateBpmn(
                bpmnGraph("dmnTask",
                        "{\"decisionKey\":\"loanDecision\"}"),
                bpmnXml(flow(task)));
        assertThat(problems).noneMatch(ValidationProblem::isError);
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task)));
        assertThat(compiled).contains(">loanDecision<");
    }

    @Test
    void attrOnlyGhostStillBlocked() throws Exception {
        var problems = validateBpmnXmlOnly(bpmnXml(flow(
                "<serviceTask id=\"t1\" flowable:type=\"dmn\" "
                        + "flowable:decisionTableReferenceKey="
                        + "\"ghostDecision\"/>")));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND
                        .equals(p.id()));
    }

    // ---------- IDREF42: ensurer governing-only shapes ----------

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

    @Test
    void ensurerDecisionRefOnlyEnsures() {
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        ensurer(dmnRuntime).ensureForXmlTracked("default", cmmnXml(
                "<cmmn:decisionTask id=\"t1\" "
                        + "decisionRef=\"loanDecision\"/>"));
        org.mockito.Mockito.verify(dmnRuntime)
                .deployIfAbsentTracked("default", "loanDecision");
    }

    @Test
    void ensurerImplementationOnlyEnsures() {
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        ensurer(dmnRuntime).ensureForXmlTracked("default", bpmnXml(flow(
                "<businessRuleTask id=\"t1\" "
                        + "implementation=\"loanDecision\"/>")));
        org.mockito.Mockito.verify(dmnRuntime)
                .deployIfAbsentTracked("default", "loanDecision");
    }

    // ---------- IDREF43: attr hai dạng conflict ----------

    @Test
    void dualFormTableAttrConflictBlocked() throws Exception {
        String task = "<serviceTask id=\"t1\" flowable:type=\"dmn\" "
                + "decisionTableReferenceKey=\"loanDecision\" "
                + "flowable:decisionTableReferenceKey=\"otherDecision\"/>";
        var problems = validateBpmnXmlOnly(bpmnXml(flow(task)));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task))))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void dualFormTypeConflictBlocked() throws Exception {
        String task = "<serviceTask id=\"t1\" type=\"dmn\" "
                + "flowable:type=\"java\" "
                + "flowable:decisionTableReferenceKey=\"loanDecision\"/>";
        var problems = validateBpmnXmlOnly(bpmnXml(flow(task)));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
    }

    @Test
    void dualFormImplementationConflictBlocked() throws Exception {
        String task = "<businessRuleTask id=\"t1\" "
                + "implementation=\"loanDecision\" "
                + "flowable:implementation=\"otherDecision\"/>";
        var problems = validateBpmnXmlOnly(bpmnXml(flow(task)));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
    }

    @Test
    void dualFormDecisionRefConflictBlockedCmmn() throws Exception {
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "decisionRef=\"loanDecision\" "
                + "flowable:decisionRef=\"otherDecision\"/>");
        var problems = cmmnValidator().validateProblems("default", "c1",
                mapper.readTree("{\"nodes\":[],\"edges\":[],"
                        + "\"sentries\":[],\"caseProps\":{}}"), xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_CONFLICT
                        .equals(p.id()));
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml))
                .isInstanceOf(EngineException.class);
    }

    @Test
    void dualFormSameValueGuard() throws Exception {
        String task = "<serviceTask id=\"t1\" type=\"dmn\" "
                + "flowable:type=\"dmn\" "
                + "decisionTableReferenceKey=\"loanDecision\" "
                + "flowable:decisionTableReferenceKey=\"loanDecision\"/>";
        var problems = validateBpmnXmlOnly(bpmnXml(flow(task)));
        assertThat(problems).noneMatch(ValidationProblem::isError);
        assertThat(new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task))))
                .contains(">loanDecision<");
    }

    @Test
    void dualFormSameValueNormalizesPlainType() {
        // Live 43c: plain type="dmn" is not allowed on a BPMN
        // serviceTask (engine XSD) — compiler keeps one
        // flowable:type form.
        String task = "<serviceTask id=\"t1\" type=\"dmn\" "
                + "flowable:type=\"dmn\" "
                + "decisionTableReferenceKey=\"loanDecision\" "
                + "flowable:decisionTableReferenceKey=\"loanDecision\"/>";
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task)));
        assertThat(compiled).contains("flowable:type=\"dmn\"")
                .doesNotContain(" type=\"dmn\"");
    }

    @Test
    void decisionRefOnlyNormalizesToFlowableForms() {
        // INT-REV-RUNTIME-1 reopen (QA1/QA2) sửa claim Live
        // 42a: engine chỉ đọc plain decisionRef trỏ khai báo
        // <decision externalRef>; flowable forms bị converter
        // bỏ qua, start decisionKey null. Compiler giữ plain
        // decisionRef + đảm bảo khai báo trên deploy copy.
        String compiled = new ModelTypeTaskCompiler().compile(
                cmmnXml("<cmmn:decisionTask id=\"t1\" "
                        + "decisionRef=\"loanDecision\"/>"));
        assertThat(compiled)
                .contains("decisionRef=\"loanDecision\"")
                .contains("externalRef=\"loanDecision\"")
                .doesNotContain("flowable:decisionRef")
                .doesNotContain("decisionTableReferenceKey");
    }

    // ---------- IDREF47: vendor namespace metadata ----------

    @Test
    void vendorElementNotEnsuredOrRewritten() {
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        String task = "<vendor:serviceTask id=\"v1\" "
                + "vendor:type=\"dmn\">"
                + "<vendor:extensionElements>"
                + "<sr:reference decisionKey=\"loanDecision\" "
                + "decisionServiceKey=\"loanDecisionService\"/>"
                + "</vendor:extensionElements>"
                + "</vendor:serviceTask>";
        String xml = bpmnXml(flow("<userTask id=\"t1\"/>") + task);
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        org.mockito.Mockito.verify(dmnRuntime,
                org.mockito.Mockito.never())
                .deployIfAbsentTracked(anyString(), anyString());
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        // MRR-324: subtree vendor ngoài extension model bị
        // strip khỏi deploy copy (engine XSD chối placement),
        // stored XML giữ nguyên; không rewrite thành delegate.
        assertThat(compiled).doesNotContain("vendor:serviceTask")
                .contains("userTask")
                .doesNotContain("delegateExpression");
    }

    @Test
    void vendorBusinessRuleTaskNotRewritten() {
        String xml = bpmnXml(flow("<userTask id=\"t1\"/>")
                + "<vendor:businessRuleTask id=\"v1\" "
                + "implementation=\"loanDecision\"/>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled)
                .doesNotContain("vendor:businessRuleTask")
                .contains("userTask");
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        org.mockito.Mockito.verify(dmnRuntime,
                org.mockito.Mockito.never())
                .deployIfAbsentTracked(anyString(), anyString());
    }

    @Test
    void vendorProcessRefAttrNotGoverning() throws Exception {
        // processRef ngoại namespace là metadata: processTask thật
        // thiếu processRef vẫn error missing, không được cứu.
        String xml = cmmnXml("<cmmn:processTask id=\"t1\" "
                + "vendor:processRef=\"childProc\"/>");
        var problems = cmmnValidator().validateProblems("default", "c1",
                mapper.readTree("{\"nodes\":[],\"edges\":[],"
                        + "\"sentries\":[],\"caseProps\":{}}"), xml);
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_MISSING
                        .equals(p.id()));
    }

    // ---------- IDREF45: runtime sr trùng attr ----------

    @Test
    void runtimeSrDuplicateAttrConflictFails() {
        var element = new org.flowable.bpmn.model.ExtensionElement();
        element.setNamespacePrefix("sr");
        element.addAttribute(new org.flowable.bpmn.model
                .ExtensionAttribute("notificationKey", "firstKey"));
        element.addAttribute(new org.flowable.bpmn.model
                .ExtensionAttribute("notificationKey", "secondKey"));
        assertThatThrownBy(() -> SrReference.fromBpmn(
                Map.of("reference", List.of(element))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("notificationKey");
    }

    @Test
    void runtimeSrDuplicateAttrSameValueGuard() {
        var element = new org.flowable.cmmn.model.ExtensionElement();
        element.setNamespacePrefix("sr");
        for (String value : List.of("sameKey", " sameKey ")) {
            var attr = new org.flowable.cmmn.model
                    .ExtensionAttribute("notificationKey");
            attr.setValue(value);
            element.addAttribute(attr);
        }
        SrReference merged = SrReference.fromCmmn(
                Map.of("reference", List.of(element)));
        assertThat(merged.get("notificationKey")).isEqualTo("sameKey");
    }

    // ---------- IDREF44: governing+explicit unreadable ----------

    private static String dmnXml(String entry) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\""
                + " id=\"definitions_loanDecision\" name=\"Loan\""
                + " namespace=\"http://flowable.org/dmn\">"
                + "<decision id=\"loanDecision\" name=\"Loan Decision\">"
                + "<decisionTable id=\"loanDecisionTable\" hitPolicy=\"FIRST\">"
                + "<input id=\"in1\" label=\"in\">"
                + "<inputExpression id=\"inExpr\" typeRef=\"number\">"
                + "<text>salary</text></inputExpression></input>"
                + "<output id=\"out1\" label=\"approved\" name=\"approved\""
                + " typeRef=\"boolean\"/>"
                + "<rule id=\"r1\"><inputEntry id=\"e1\"><text>" + entry
                + "</text></inputEntry>"
                + "<outputEntry id=\"o1\"><text>true</text></outputEntry>"
                + "</rule></decisionTable></decision></definitions>";
    }

    private static final String DEPLOYED_XML = dmnXml("&gt;= 1000");

    private static final class FakeDmn {
        record Deployed(String deploymentId, int version, String xml) {
        }

        final Map<String, Deployed> byTenantKey = new HashMap<>();
        final List<String> deployments = new ArrayList<>();
        final java.util.Set<String> missingResources =
                new java.util.HashSet<>();
        int sequence;

        DmnRuntimeService service() {
            ModelingDefinitionService definitions =
                    mock(ModelingDefinitionService.class);
            when(definitions.getRequired(anyString(), anyString(),
                    anyString())).thenAnswer(inv ->
                    new EngineDefinition("dmn", "loanDecision",
                            "Loan", 2, inv.getArgument(0), null,
                            DEPLOYED_XML, Instant.now()));
            DmnDeployValidationGuard validation =
                    mock(DmnDeployValidationGuard.class);
            doAnswer(inv -> null).when(validation)
                    .requireDeployable(anyString(), any());
            DmnRepositoryService repository =
                    mock(DmnRepositoryService.class);
            when(repository.createDeployment()).thenAnswer(inv -> {
                DmnDeploymentBuilder builder =
                        mock(DmnDeploymentBuilder.class);
                String[] name = new String[1];
                String[] xml = new String[1];
                String[] tenant = new String[1];
                when(builder.name(anyString())).thenAnswer(a -> {
                    name[0] = a.getArgument(0);
                    return builder;
                });
                when(builder.addString(anyString(), anyString()))
                        .thenAnswer(a -> {
                            xml[0] = a.getArgument(1);
                            return builder;
                        });
                when(builder.tenantId(anyString())).thenAnswer(a -> {
                    tenant[0] = a.getArgument(0);
                    return builder;
                });
                when(builder.deploy()).thenAnswer(a -> {
                    String id = "dep-" + (++sequence);
                    String tenantKey = tenant[0] == null ? ""
                            : tenant[0];
                    int version = byTenantKey.getOrDefault(
                            tenantKey + "|" + name[0],
                            new Deployed(id, 0, null)).version() + 1;
                    byTenantKey.put(tenantKey + "|" + name[0],
                            new Deployed(id, version, xml[0]));
                    deployments.add(tenant[0]);
                    DmnDeployment deployment =
                            mock(DmnDeployment.class);
                    when(deployment.getId()).thenReturn(id);
                    return deployment;
                });
                return builder;
            });
            when(repository.createDecisionQuery()).thenAnswer(inv -> {
                DmnDecisionQuery query = mock(DmnDecisionQuery.class);
                String[] key = new String[1];
                String[] tenant = new String[1];
                String[] deploymentId = new String[1];
                when(query.decisionKey(anyString())).thenAnswer(a -> {
                    key[0] = a.getArgument(0);
                    return query;
                });
                when(query.latestVersion()).thenReturn(query);
                when(query.decisionWithoutTenantId()).thenAnswer(a -> {
                    tenant[0] = "";
                    return query;
                });
                when(query.decisionTenantId(anyString()))
                        .thenAnswer(a -> {
                            tenant[0] = a.getArgument(0);
                            return query;
                        });
                when(query.deploymentId(anyString())).thenAnswer(a -> {
                    deploymentId[0] = a.getArgument(0);
                    return query;
                });
                when(query.singleResult()).thenAnswer(a -> {
                    Deployed found = null;
                    String foundKey = key[0];
                    if (deploymentId[0] != null) {
                        for (var e : byTenantKey.entrySet()) {
                            if (e.getValue().deploymentId()
                                    .equals(deploymentId[0])) {
                                found = e.getValue();
                                foundKey = e.getKey().split("\\|", 2)[1];
                            }
                        }
                    } else {
                        found = byTenantKey.get(
                                (tenant[0] == null ? "" : tenant[0])
                                        + "|" + key[0]);
                    }
                    if (found == null) {
                        return null;
                    }
                    DmnDecision decision = mock(DmnDecision.class);
                    Deployed deployed = found;
                    String decisionKey = foundKey;
                    when(decision.getDeploymentId())
                            .thenReturn(deployed.deploymentId());
                    when(decision.getVersion())
                            .thenReturn(deployed.version());
                    when(decision.getResourceName())
                            .thenReturn(decisionKey + ".dmn.xml");
                    when(decision.getKey()).thenReturn(decisionKey);
                    return decision;
                });
                return query;
            });
            when(repository.getResourceAsStream(anyString(),
                    anyString())).thenAnswer(inv -> {
                String deploymentId = inv.getArgument(0);
                if (missingResources.contains(deploymentId)) {
                    return null;
                }
                for (Deployed d : byTenantKey.values()) {
                    if (d.deploymentId().equals(deploymentId)) {
                        return new ByteArrayInputStream(d.xml()
                                .getBytes(StandardCharsets.UTF_8));
                    }
                }
                return null;
            });
            return new DmnRuntimeService(definitions, validation,
                    repository, mock(DmnDecisionService.class),
                    new DmnDecisionServiceCompiler());
        }

        void seedDeployed(String tenant, String xml) {
            String id = "seed-" + (++sequence);
            byTenantKey.put((tenant == null ? "" : tenant)
                    + "|loanDecision", new Deployed(id, 1, xml));
        }
    }

    @Test
    void deployIfAbsentBothUnreadableFailsClosed() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", DEPLOYED_XML);
        fake.missingResources.add(fake.byTenantKey
                .get("|loanDecision").deploymentId());
        fake.missingResources.add(fake.byTenantKey
                .get("default|loanDecision").deploymentId());
        assertThatThrownBy(() -> fake.service()
                .deployIfAbsent("default", "loanDecision"))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("deployed");
        assertThat(fake.deployments).isEmpty();
    }

    @Test
    void deployIfAbsentExplicitUnreadableGoverningReadableGuard() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", DEPLOYED_XML);
        fake.missingResources.add(fake.byTenantKey
                .get("default|loanDecision").deploymentId());
        fake.service().deployIfAbsent("default", "loanDecision");
        fake.service().deployIfAbsent("default", "loanDecision");
        assertThat(fake.deployments).isEmpty();
    }
}
