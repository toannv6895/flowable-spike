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
 * Permanent regression MRR-298..306 (W2-BPMN-REV-IDREF34/35/36/37
 * major assurance, 38 minor assurance, 39 minor fast; 40 frontend
 * vitest riêng): processRef child chuẩn/dual-shape, decisionKey
 * governing theo XML element + extractor precedence dùng chung,
 * ensurer chỉ element governing thật, processRef thiếu/ghost error
 * mọi tenant (quyết định coordinator, residual IDREF30), explicit
 * copy unreadable không mint version, sr xmlns không conflict FP.
 */
class ModelReferenceRootFixIdref34353637383940Test {

    private final ObjectMapper mapper = new ObjectMapper();

    // ---------- helpers ----------

    private static String bpmnXml(String inner) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFix3Proc\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static String flow(String taskXml) {
        return "<startEvent id=\"start\"/>" + taskXml
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" targetRef=\"end\"/>";
    }

    private List<ValidationProblem> validateBpmn(String graph, String xml)
            throws Exception {
        return new BpmnValidator(new XmlInspector()).validateProblems(
                "default", "rootFix3Proc", mapper.readTree(graph), xml);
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

    private CmmnValidator cmmnValidator() {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.exists(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> "childProc".equals(inv.getArgument(2)));
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(definitions, null, null,
                        null, null, null, null), new ModelTypeTaskCompiler());
    }

    private static String cmmnXml(String processTaskXml) {
        return "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" id=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + processTaskXml
                + "</cmmn:casePlanModel></cmmn:case></cmmn:definitions>";
    }

    private List<ValidationProblem> validateCmmn(String tenant,
            String graphProps, String processTaskXml) throws Exception {
        String content = "{\"nodes\":[{\"id\":\"t1\","
                + "\"type\":\"processTask\",\"props\":" + graphProps
                + "}],\"edges\":[],\"sentries\":[],\"caseProps\":{}}";
        return cmmnValidator().validateProblems(tenant, "c1",
                mapper.readTree(content), cmmnXml(processTaskXml));
    }

    // ---------- IDREF34: processRefExpression child / dual ----------

    @Test
    void cmmnNativeChildExpressionGuard() throws Exception {
        // Shape chuẩn engine/import: child expression, không attr.
        var problems = validateCmmn("tenant-b",
                "{\"processKey\":\"${childKey}\"}",
                "<cmmn:processTask id=\"t1\">"
                        + "<cmmn:processRefExpression>${childKey}"
                        + "</cmmn:processRefExpression>"
                        + "</cmmn:processTask>");
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    @Test
    void cmmnAttrChildConflictIsError() throws Exception {
        var problems = validateCmmn("tenant-b",
                "{\"processKey\":\"childProc\"}",
                "<cmmn:processTask id=\"t1\" "
                        + "flowable:processRef=\"childProc\">"
                        + "<cmmn:processRefExpression>${otherKey}"
                        + "</cmmn:processRefExpression>"
                        + "</cmmn:processTask>");
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_CONFLICT.equals(p.id()));
    }

    @Test
    void cmmnTwoAttrFormsConflictIsError() throws Exception {
        var problems = validateCmmn("tenant-b",
                "{\"processKey\":\"childProc\"}",
                "<cmmn:processTask id=\"t1\" "
                        + "flowable:processRef=\"childProc\" "
                        + "processRef=\"otherProc\"/>");
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_TASK_REFERENCE_CONFLICT.equals(p.id()));
    }

    @Test
    void compilerRejectsAttrChildConflict() {
        String xml = cmmnXml("<cmmn:processTask id=\"t1\" "
                + "flowable:processRef=\"childProc\">"
                + "<cmmn:processRefExpression>${otherKey}"
                + "</cmmn:processRefExpression></cmmn:processTask>");
        assertThatThrownBy(() -> new ModelTypeTaskCompiler()
                .compile(xml, "tenant-b"))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("processRef");
    }

    @Test
    void compilerAttrChildSameExpressionGuard() {
        String xml = cmmnXml("<cmmn:processTask id=\"t1\" "
                + "flowable:processRef=\"${childKey}\">"
                + "<cmmn:processRefExpression>${childKey}"
                + "</cmmn:processRefExpression></cmmn:processTask>");
        String compiled = new ModelTypeTaskCompiler().compile(xml,
                "tenant-b");
        assertThat(compiled).contains("processRefExpression")
                .doesNotContain("processRef=\"${childKey}\"");
        assertThat(compiled.split("processRefExpression").length)
                .isEqualTo(3); // một cặp thẻ mở/đóng
    }

    // ---------- IDREF37/30: default missing/ghost error ----------

    @Test
    void cmmnMissingProcessRefDefaultIsError() throws Exception {
        var problems = validateCmmn("default", "{}",
                "<cmmn:processTask id=\"t1\"/>");
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_MISSING
                        .equals(p.id()));
    }

    @Test
    void cmmnGhostProcessRefDefaultIsError() throws Exception {
        var problems = validateCmmn("default",
                "{\"processKey\":\"ghostProc\"}",
                "<cmmn:processTask id=\"t1\" "
                        + "flowable:processRef=\"ghostProc\"/>");
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND
                        .equals(p.id()));
    }

    @Test
    void cmmnProcessRefDefaultExistsGuard() throws Exception {
        var problems = validateCmmn("default",
                "{\"processKey\":\"childProc\"}",
                "<cmmn:processTask id=\"t1\" "
                        + "flowable:processRef=\"childProc\"/>");
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    // ---------- IDREF35: decisionKey governing theo XML element ----------

    @Test
    void businessGraphServiceXmlSrOnlyIsMismatch() throws Exception {
        var problems = validateBpmn(
                bpmnGraph("businessRuleTask",
                        "{\"decisionKey\":\"loanDecision\"}"),
                bpmnXml(flow("<serviceTask id=\"t1\">"
                        + "<extensionElements>"
                        + "<sr:reference decisionKey=\"loanDecision\"/>"
                        + "</extensionElements></serviceTask>")));
        assertThat(problems).anyMatch(p -> p.isError()
                && (ProblemIds.BPMN_CONTENT_XML_MISMATCH.equals(p.id())
                        || ProblemIds.BPMN_SERVICE_IMPLEMENTATION_MISSING
                                .equals(p.id())));
    }

    @Test
    void businessGraphBusinessXmlEditorShapeGuard() throws Exception {
        var problems = validateBpmn(
                bpmnGraph("businessRuleTask",
                        "{\"decisionKey\":\"loanDecision\"}"),
                bpmnXml(flow("<businessRuleTask id=\"t1\" "
                        + "implementation=\"loanDecision\">"
                        + "<extensionElements>"
                        + "<sr:reference decisionKey=\"loanDecision\"/>"
                        + "</extensionElements></businessRuleTask>")));
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    @Test
    void duplicateDecisionFieldConflictIsError() throws Exception {
        String task = "<serviceTask id=\"t1\" flowable:type=\"dmn\">"
                + "<extensionElements>"
                + "<flowable:field name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field>"
                + "<flowable:field name=\"decisionTableReferenceKey\">"
                + "<flowable:string>otherDecision</flowable:string>"
                + "</flowable:field>"
                + "</extensionElements></serviceTask>";
        var problems = validateBpmn(
                bpmnGraph("dmnTask",
                        "{\"decisionKey\":\"loanDecision\"}"),
                bpmnXml(flow(task)));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT.equals(p.id()));
    }

    @Test
    void fieldGovernsOverGhostAttrGuard() throws Exception {
        // Attr ghost + field thật: field governing, không chặn oan.
        String task = "<serviceTask id=\"t1\" flowable:type=\"dmn\" "
                + "flowable:decisionTableReferenceKey=\"ghostDecision\">"
                + "<extensionElements>"
                + "<flowable:field name=\"decisionTableReferenceKey\">"
                + "<flowable:string>loanDecision</flowable:string>"
                + "</flowable:field>"
                + "<sr:reference decisionKey=\"loanDecision\"/>"
                + "</extensionElements></serviceTask>";
        var problems = validateBpmn(
                bpmnGraph("dmnTask",
                        "{\"decisionKey\":\"loanDecision\"}"),
                bpmnXml(flow(task)));
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    // ---------- IDREF36: ensurer chỉ governing thật ----------

    private ReferencedDecisionDmnEnsurer ensurer(
            DmnRuntimeService dmnRuntime) {
        var decisions = mock(com.example.spike.decisionservice
                .infrastructure.persistence
                .DecisionServiceDefinitionRepository.class);
        var definitions = mock(com.example.spike.engineshared.api.EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(java.util.Optional.of(new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        return new ReferencedDecisionDmnEnsurer(
                Step7cDevAFakes.decisionServiceCatalog(decisions), definitions,
                dmnRuntime, mock(com.example.spike.engineshared.api.SrReferenceResolverPort.class));
    }

    @Test
    void ensurerIgnoresDecisionMetadataOnNonGoverningElements() {
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        String xml = bpmnXml(
                "<startEvent id=\"start\"><extensionElements>"
                        + "<sr:reference decisionKey=\"loanDecision\"/>"
                        + "</extensionElements></startEvent>"
                        + "<userTask id=\"t1\"><extensionElements>"
                        + "<sr:reference decisionKey=\"loanDecision\" "
                        + "decisionServiceKey=\"loanDecisionService\"/>"
                        + "<flowable:field "
                        + "name=\"decisionTableReferenceKey\">"
                        + "<flowable:string>loanDecision</flowable:string>"
                        + "</flowable:field>"
                        + "</extensionElements></userTask>"
                        + "<endEvent id=\"end\"/>"
                        + "<sequenceFlow id=\"f1\" sourceRef=\"start\" "
                        + "targetRef=\"t1\"/>"
                        + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" "
                        + "targetRef=\"end\"/>");
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        org.mockito.Mockito.verify(dmnRuntime,
                org.mockito.Mockito.never())
                .deployIfAbsentTracked(anyString(), anyString());
    }

    @Test
    void ensurerGoverningDecisionTaskGuard() {
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        String xml = cmmnXml("<cmmn:decisionTask id=\"t1\" "
                + "flowable:decisionRef=\"loanDecision\" "
                + "flowable:decisionTableReferenceKey=\"loanDecision\"/>");
        ensurer(dmnRuntime).ensureForXmlTracked("default", xml);
        org.mockito.Mockito.verify(dmnRuntime)
                .deployIfAbsentTracked("default", "loanDecision");
    }

    // ---------- IDREF39: sr xmlns FP + trim ----------

    @Test
    void srXmlnsDeclarationIsNotConflict() {
        String task = "<serviceTask id=\"t1\"><extensionElements>"
                + "<sr:reference xmlns:sr=\"http://example.org/sr\" "
                + "notificationKey=\"loanTaskNotification\"/>"
                + "<sr:reference "
                + "xmlns:sr=\"http://example.org/other-sr\" "
                + "notificationKey=\"loanTaskNotification\"/>"
                + "</extensionElements></serviceTask>";
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task)));
        assertThat(compiled)
                .contains("delegateExpression=\"${notificationTask}\"");
    }

    @Test
    void srPaddedValueTrimmedConsistently() {
        String task = "<serviceTask id=\"t1\"><extensionElements>"
                + "<sr:reference "
                + "notificationKey=\" loanTaskNotification \"/>"
                + "<sr:reference "
                + "notificationKey=\"loanTaskNotification\"/>"
                + "</extensionElements></serviceTask>";
        String compiled = new ModelTypeTaskCompiler()
                .compile(bpmnXml(flow(task)));
        assertThat(compiled)
                .contains("delegateExpression=\"${notificationTask}\"");
    }

    @Test
    void runtimeSrReferenceSkipsXmlnsAndTrims() {
        var first = new org.flowable.bpmn.model.ExtensionElement();
        first.setNamespacePrefix("sr");
        first.addAttribute(new org.flowable.bpmn.model.ExtensionAttribute(
                "sr", "http://example.org/sr"));
        first.addAttribute(new org.flowable.bpmn.model.ExtensionAttribute(
                "notificationKey", " loanTaskNotification "));
        var second = new org.flowable.bpmn.model.ExtensionElement();
        second.setNamespacePrefix("sr");
        second.addAttribute(new org.flowable.bpmn.model.ExtensionAttribute(
                "sr", "http://example.org/other-sr"));
        second.addAttribute(new org.flowable.bpmn.model.ExtensionAttribute(
                "notificationKey", "loanTaskNotification"));
        SrReference merged = SrReference.fromBpmn(
                Map.of("reference", List.of(first, second)));
        assertThat(merged.get("notificationKey"))
                .isEqualTo("loanTaskNotification");
        assertThat(merged.get("sr")).isNull();
    }

    // ---------- IDREF38: explicit unreadable / governing null ----------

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
    private static final String STALE_XML = dmnXml("&gt;= 9999");

    /** Fake DMN engine có trạng thái (như class IDREF29-33). */
    private static final class FakeDmn {
        record Deployed(String deploymentId, int version, String xml) {
        }

        record DeploymentRecord(String tenant, String xml) {
        }

        final Map<String, Deployed> byTenantKey = new HashMap<>();
        final List<DeploymentRecord> deployments = new ArrayList<>();
        final java.util.Set<String> missingResources =
                new java.util.HashSet<>();
        String draftXml;
        int sequence;

        DmnRuntimeService service() {
            ModelingDefinitionService definitions =
                    mock(ModelingDefinitionService.class);
            when(definitions.getRequired(anyString(), anyString(),
                    anyString())).thenAnswer(inv ->
                    new EngineDefinition("dmn", "loanDecision", "Loan",
                            2, inv.getArgument(0), null, draftXml,
                            Instant.now()));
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
                    deployments.add(new DeploymentRecord(tenant[0],
                            xml[0]));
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
            when(repository.getResourceAsStream(anyString(), anyString()))
                    .thenAnswer(inv -> {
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
    void deployIfAbsentExplicitUnreadableDoesNotMintEachEnsure() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", DEPLOYED_XML);
        fake.missingResources.add(fake.byTenantKey
                .get("default|loanDecision").deploymentId());
        fake.draftXml = STALE_XML;
        var service = fake.service();
        service.deployIfAbsent("default", "loanDecision");
        service.deployIfAbsent("default", "loanDecision");
        assertThat(fake.deployments).isEmpty();
        assertThat(fake.byTenantKey.get("default|loanDecision")
                .version()).isEqualTo(1);
    }

    @Test
    void deployIfAbsentGoverningNullFailsClosedGuard() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", STALE_XML);
        fake.missingResources.add(fake.byTenantKey
                .get("|loanDecision").deploymentId());
        fake.draftXml = DEPLOYED_XML;
        assertThatThrownBy(() -> fake.service()
                .deployIfAbsent("default", "loanDecision"))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("deployed");
        assertThat(fake.deployments).isEmpty();
    }

    @Test
    void deployExplicitStaleDoesNotMintBlankAgain() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", STALE_XML);
        fake.draftXml = DEPLOYED_XML;
        var result = fake.service().deploy("default", "loanDecision");
        assertThat(result.version()).isEqualTo(1);
        assertThat(fake.deployments).hasSize(1);
        assertThat(fake.deployments.get(0).tenant())
                .isEqualTo("default");
        assertThat(fake.deployments.get(0).xml())
                .isEqualTo(DEPLOYED_XML);
        assertThat(fake.byTenantKey.get("|loanDecision").version())
                .isEqualTo(1);
    }
}
