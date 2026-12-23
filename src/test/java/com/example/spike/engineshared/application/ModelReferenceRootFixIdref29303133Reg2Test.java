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
import org.flowable.dmn.api.ExecuteDecisionBuilder;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Permanent regression MRR-288..297 (W2-BPMN-REV-IDREF29/30/31/33,
 * REG-RUNTIME2 major assurance; IDREF32 frontend có test vitest
 * riêng): mọi sr:reference trên cùng task đều được xử lý (merge,
 * xung đột chặn rõ — không first-wins), processRef graph/XML nhất
 * quán, decisionKey graph/XML/field nhất quán (§7.1), và hành vi
 * thật deployIfAbsent/evaluateDeployed (IDREF31: assert hiệu ứng
 * trên fake engine có trạng thái, không mock-verify lời gọi —
 * revert thân hàm thành deploy/refresh-latest là đỏ).
 */
class ModelReferenceRootFixIdref29303133Reg2Test {

    private final ObjectMapper mapper = new ObjectMapper();

    // ---------- helpers BPMN/CMMN ----------

    private static String bpmnXml(String inner) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"rootFix2Proc\" isExecutable=\"true\">"
                + inner + "</process></definitions>";
    }

    private static String flow(String taskXml) {
        return "<startEvent id=\"start\"/>" + taskXml
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"t1\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"t1\" targetRef=\"end\"/>";
    }

    private static String srRefs(String tag, String... refs) {
        StringBuilder ext = new StringBuilder("<extensionElements>");
        for (String ref : refs) {
            ext.append("<sr:reference ").append(ref).append("/>");
        }
        ext.append("</extensionElements>");
        return "<" + tag + " id=\"t1\">" + ext + "</" + tag + ">";
    }

    private List<ValidationProblem> validateBpmn(String graph, String xml)
            throws Exception {
        return new BpmnValidator(new XmlInspector()).validateProblems(
                "default", "rootFix2Proc", mapper.readTree(graph), xml);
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

    private static final String EMPTY_GRAPH =
            "{\"nodes\":[],\"edges\":[]}";

    // ---------- IDREF29: second sr:reference không silent ----------

    @Test
    void compilerRunsSecondSrReference() {
        String compiled = new ModelTypeTaskCompiler().compile(bpmnXml(flow(
                srRefs("serviceTask", "formKey=\"loanForm\"",
                        "notificationKey=\"loanTaskNotification\""))));
        assertThat(compiled)
                .contains("delegateExpression=\"${notificationTask}\"");
    }

    @Test
    void compilerRejectsSecondSrReferenceKindConflict() {
        // notification trước + decision sau: merged = hai kind, chặn rõ
        // thay vì chạy notification và bỏ qua decision ma.
        assertThatThrownBy(() -> new ModelTypeTaskCompiler().compile(
                bpmnXml(flow(srRefs("serviceTask",
                        "notificationKey=\"loanTaskNotification\"",
                        "decisionServiceKey=\"ghostService\"")))))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("both");
    }

    @Test
    void compilerRejectsConflictingDuplicateSrAttribute() {
        assertThatThrownBy(() -> new ModelTypeTaskCompiler().compile(
                bpmnXml(flow(srRefs("serviceTask",
                        "notificationKey=\"firstNotification\"",
                        "notificationKey=\"secondNotification\"")))))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("notificationKey");
    }

    @Test
    void compilerSameDuplicateSrAttributeGuard() {
        String compiled = new ModelTypeTaskCompiler().compile(bpmnXml(flow(
                srRefs("serviceTask",
                        "notificationKey=\"loanTaskNotification\"",
                        "notificationKey=\"loanTaskNotification\""))));
        assertThat(compiled)
                .contains("delegateExpression=\"${notificationTask}\"");
    }

    @Test
    void bpmnValidatorSeesSecondSrReferenceOnUserTask() throws Exception {
        var problems = validateBpmn(EMPTY_GRAPH, bpmnXml(flow(
                srRefs("userTask", "formKey=\"loanForm\"",
                        "notificationKey=\"loanTaskNotification\""))));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT
                        .equals(p.id()));
    }

    @Test
    void bpmnValidatorMergedSrGuard() throws Exception {
        var problems = validateBpmn(EMPTY_GRAPH, bpmnXml(flow(
                srRefs("serviceTask", "formKey=\"loanForm\"",
                        "notificationKey=\"loanTaskNotification\""))));
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    @Test
    void bpmnValidatorConflictingDuplicateSrIsError() throws Exception {
        var problems = validateBpmn(EMPTY_GRAPH, bpmnXml(flow(
                srRefs("serviceTask",
                        "notificationKey=\"firstNotification\"",
                        "notificationKey=\"secondNotification\""))));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_TASK_REFERENCE_CONFLICT.equals(p.id()));
    }

    @Test
    void runtimeSrReferenceMergesAllReferences() {
        var first = new org.flowable.bpmn.model.ExtensionElement();
        first.setName("reference");
        first.setNamespacePrefix("sr");
        first.addAttribute(new org.flowable.bpmn.model.ExtensionAttribute(
                "formKey", "loanForm"));
        var second = new org.flowable.bpmn.model.ExtensionElement();
        second.setName("reference");
        second.setNamespacePrefix("sr");
        second.addAttribute(new org.flowable.bpmn.model.ExtensionAttribute(
                "notificationKey", "loanTaskNotification"));
        SrReference merged = SrReference.fromBpmn(
                Map.of("reference", List.of(first, second)));
        assertThat(merged.get("formKey")).isEqualTo("loanForm");
        assertThat(merged.get("notificationKey"))
                .isEqualTo("loanTaskNotification");
    }

    @Test
    void runtimeSrReferenceConflictThrows() {
        var first = new org.flowable.bpmn.model.ExtensionElement();
        first.setNamespacePrefix("sr");
        first.addAttribute(new org.flowable.bpmn.model.ExtensionAttribute(
                "notificationKey", "firstNotification"));
        var second = new org.flowable.bpmn.model.ExtensionElement();
        second.setNamespacePrefix("sr");
        second.addAttribute(new org.flowable.bpmn.model.ExtensionAttribute(
                "notificationKey", "secondNotification"));
        assertThatThrownBy(() -> SrReference.fromBpmn(
                Map.of("reference", List.of(first, second))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("notificationKey");
    }

    // ---------- IDREF30: processRef graph/XML ----------

    private CmmnValidator cmmnValidator() {
        ModelingDefinitionService definitions =
                mock(ModelingDefinitionService.class);
        when(definitions.exists(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> "tenant-b".equals(inv.getArgument(0))
                        && "childProc".equals(inv.getArgument(2)));
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(definitions, null, null,
                        null, null, null, null), new ModelTypeTaskCompiler());
    }

    private List<ValidationProblem> validateCmmnProcess(String tenant,
            String graphProps, String xmlAttrs) throws Exception {
        String content = "{\"nodes\":[{\"id\":\"t1\","
                + "\"type\":\"processTask\",\"props\":" + graphProps
                + "}],\"edges\":[],\"sentries\":[],\"caseProps\":{}}";
        String xml = "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" "
                + "xmlns:sr=\"http://example.org/sr\" id=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + "<cmmn:processTask id=\"t1\" " + xmlAttrs + "/>"
                + "</cmmn:casePlanModel></cmmn:case></cmmn:definitions>";
        return cmmnValidator().validateProblems(tenant, "c1",
                mapper.readTree(content), xml);
    }

    @Test
    void cmmnGraphProcessRefExpressionNonDefaultGuard() throws Exception {
        var problems = validateCmmnProcess("tenant-b",
                "{\"processKey\":\"${childKey}\"}",
                "flowable:processRef=\"${childKey}\"");
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    @Test
    void cmmnGraphProcessRefMalformedExpressionIsError()
            throws Exception {
        var problems = validateCmmnProcess("tenant-b",
                "{\"processKey\":\"${childKey\"}",
                "flowable:processRef=\"${childKey\"");
        assertThat(problems).anyMatch(ValidationProblem::isError);
    }

    @Test
    void cmmnProcessRefGraphXmlMismatchIsError() throws Exception {
        // Graph expression, XML plain own-tenant: deploy chạy XML,
        // diagram khai khác — mismatch, không valid lặng lẽ.
        var problems = validateCmmnProcess("tenant-b",
                "{\"processKey\":\"${childKey}\"}",
                "flowable:processRef=\"childProc\"");
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_CONTENT_XML_MISMATCH.equals(p.id()));
    }

    @Test
    void cmmnMissingProcessRefNonDefaultIsError() throws Exception {
        var problems = validateCmmnProcess("tenant-b", "{}", "");
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_MISSING
                        .equals(p.id()));
    }

    @Test
    void cmmnMissingProcessRefDefaultIsError() throws Exception {
        // IDREF37 (quyết định coordinator 2026-12-22): default nâng
        // ERROR như non-default, bỏ warning draft-default.
        var problems = validateCmmnProcess("default", "{}", "");
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.CMMN_PROCESS_REFERENCE_MISSING
                        .equals(p.id()));
    }

    @Test
    void cmmnProcessRefExistsGuard() throws Exception {
        var problems = validateCmmnProcess("tenant-b",
                "{\"processKey\":\"childProc\"}",
                "flowable:processRef=\"childProc\"");
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    // ---------- REG-RUNTIME2: decisionKey graph/XML/field ----------

    private List<ValidationProblem> validateDmnGraph(String xmlTask)
            throws Exception {
        return validateBpmn(
                bpmnGraph("dmnTask",
                        "{\"decisionKey\":\"loanDecision\"}"),
                bpmnXml(flow(xmlTask)));
    }

    private static String dmnFieldTask(String fieldKey, String srAttrs) {
        String field = fieldKey == null ? ""
                : "<flowable:field name=\"decisionTableReferenceKey\">"
                        + "<flowable:string>" + fieldKey
                        + "</flowable:string></flowable:field>";
        String sr = srAttrs == null ? ""
                : "<sr:reference " + srAttrs + "/>";
        return "<serviceTask id=\"t1\" flowable:type=\"dmn\">"
                + "<extensionElements>" + field + sr
                + "</extensionElements></serviceTask>";
    }

    @Test
    void reg2GraphDecisionKeyXmlNoopIsMismatch() throws Exception {
        var problems = validateDmnGraph(
                "<serviceTask id=\"t1\" "
                        + "flowable:delegateExpression=\"${noop}\"/>");
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_CONTENT_XML_MISMATCH.equals(p.id()));
    }

    @Test
    void reg2GraphDecisionKeyXmlFieldOtherIsMismatch() throws Exception {
        var problems = validateDmnGraph(dmnFieldTask("otherDecision",
                "decisionKey=\"loanDecision\""));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_CONTENT_XML_MISMATCH.equals(p.id()));
    }

    @Test
    void reg2XmlDmnMissingFieldWithGraphIsError() throws Exception {
        var problems = validateDmnGraph(dmnFieldTask(null,
                "decisionKey=\"loanDecision\""));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_DMN_DECISION_MISSING.equals(p.id()));
    }

    @Test
    void reg2GraphXmlDecisionAgreeGuard() throws Exception {
        var problems = validateDmnGraph(dmnFieldTask("loanDecision",
                "decisionKey=\"loanDecision\""));
        assertThat(problems).noneMatch(ValidationProblem::isError);
    }

    @Test
    void reg2SrDecisionKeyStaleVsFieldIsMismatch() throws Exception {
        // Graph khớp field, nhưng sr decisionKey trong XML lệch field:
        // XML tự mâu thuẫn, không để metadata stale cai trị lặng lẽ.
        var problems = validateDmnGraph(dmnFieldTask("loanDecision",
                "decisionKey=\"otherDecision\""));
        assertThat(problems).anyMatch(p -> p.isError()
                && ProblemIds.BPMN_CONTENT_XML_MISMATCH.equals(p.id()));
    }

    // ---------- IDREF31/33: hành vi thật deployIfAbsent/evaluate ----------

    private static String dmnXml(String inputVar, String typeRef,
            String entry) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\""
                + " id=\"definitions_loanDecision\" name=\"Loan\""
                + " namespace=\"http://flowable.org/dmn\">"
                + "<decision id=\"loanDecision\" name=\"Loan Decision\">"
                + "<decisionTable id=\"loanDecisionTable\" hitPolicy=\"FIRST\">"
                + "<input id=\"in1\" label=\"in\">"
                + "<inputExpression id=\"inExpr\" typeRef=\"" + typeRef
                + "\"><text>" + inputVar + "</text></inputExpression>"
                + "</input>"
                + "<output id=\"out1\" label=\"approved\" name=\"approved\""
                + " typeRef=\"boolean\"/>"
                + "<rule id=\"r1\"><inputEntry id=\"e1\"><text>" + entry
                + "</text></inputEntry>"
                + "<outputEntry id=\"o1\"><text>true</text></outputEntry>"
                + "</rule></decisionTable></decision></definitions>";
    }

    /** Fake DMN engine có trạng thái: deployment ghi lại thật. */
    private static final class FakeDmn {
        record Deployed(String deploymentId, int version, String xml) {
        }

        record DeploymentRecord(String tenant, String key, String xml) {
        }

        final Map<String, Deployed> byTenantKey = new HashMap<>();
        final List<DeploymentRecord> deployments = new ArrayList<>();
        final java.util.Set<String> missingResources =
                new java.util.HashSet<>();
        final List<Map<String, Object>> executedVariables =
                new ArrayList<>();
        String draftXml;
        boolean draftInvalid;
        int validationCalls;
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
            doAnswer(inv -> {
                validationCalls++;
                if (draftInvalid) {
                    throw new EngineException("VALIDATION_FAILED",
                            422, "draft invalid");
                }
                return null;
            }).when(validation).requireDeployable(anyString(), any());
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
                            name[0], xml[0]));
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
            DmnDecisionService decisionService =
                    mock(DmnDecisionService.class);
            when(decisionService.createExecuteDecisionBuilder())
                    .thenAnswer(inv -> {
                        ExecuteDecisionBuilder builder =
                                mock(ExecuteDecisionBuilder.class);
                        Map<String, Object>[] vars = new Map[1];
                        when(builder.decisionKey(anyString()))
                                .thenReturn(builder);
                        when(builder.tenantId(anyString()))
                                .thenReturn(builder);
                        when(builder.variables(any())).thenAnswer(a -> {
                            vars[0] = a.getArgument(0);
                            return builder;
                        });
                        when(builder.execute()).thenAnswer(a -> {
                            executedVariables.add(vars[0]);
                            return List.of(Map.of("approved", true));
                        });
                        return builder;
                    });
            return new DmnRuntimeService(definitions, validation,
                    repository, decisionService,
                    new DmnDecisionServiceCompiler());
        }

        void seedDeployed(String tenant, String xml) {
            String id = "seed-" + (++sequence);
            byTenantKey.put((tenant == null ? "" : tenant)
                    + "|loanDecision", new Deployed(id, 1, xml));
        }
    }

    private static final String DEPLOYED_XML =
            dmnXml("salary", "number", "&gt;= 1000");
    private static final String DRAFT_XML =
            dmnXml("riskTier", "string", "!= \"HIGH\"");

    @Test
    void deployIfAbsentDoesNotPromoteNewerDraft() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", DEPLOYED_XML);
        fake.draftXml = DRAFT_XML;
        var result = fake.service().deployIfAbsent("default",
                "loanDecision");
        assertThat(result.version()).isEqualTo(1);
        assertThat(fake.deployments).isEmpty();
        assertThat(fake.validationCalls).isZero();
        assertThat(fake.byTenantKey.get("|loanDecision").xml())
                .isEqualTo(DEPLOYED_XML);
    }

    @Test
    void deployIfAbsentInvalidDraftDoesNotBlock() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", DEPLOYED_XML);
        fake.draftXml = DRAFT_XML;
        fake.draftInvalid = true;
        var result = fake.service().deployIfAbsent("default",
                "loanDecision");
        assertThat(result.version()).isEqualTo(1);
        assertThat(fake.deployments).isEmpty();
    }

    @Test
    void deployIfAbsentFirstDeployGuard() {
        FakeDmn fake = new FakeDmn();
        fake.draftXml = DEPLOYED_XML;
        var result = fake.service().deployIfAbsent("default",
                "loanDecision");
        assertThat(result.version()).isEqualTo(1);
        assertThat(fake.deployments).hasSize(2);
        assertThat(fake.deployments)
                .allMatch(d -> DEPLOYED_XML.equals(d.xml()));
    }

    @Test
    void evaluateDeployedUsesDeployedXmlNotDraft() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", DEPLOYED_XML);
        fake.draftXml = DRAFT_XML;
        fake.draftInvalid = true;
        var result = fake.service().evaluateDeployedDecision("default",
                "loanDecision", null, Map.of("salary", "1500"));
        assertThat(result.result()).containsEntry("approved", true);
        assertThat(result.warnings()).isEmpty();
        assertThat(fake.deployments).isEmpty();
        assertThat(fake.validationCalls).isZero();
        // Coercion theo XML đã deploy (salary number), không theo draft.
        assertThat(fake.executedVariables).hasSize(1);
        assertThat(fake.executedVariables.get(0).get("salary"))
                .isEqualTo(1500.0);
    }

    @Test
    void evaluateDeployedNullResourceFailsClosedNotDraft() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", DEPLOYED_XML);
        fake.missingResources.add(
                fake.byTenantKey.get("|loanDecision").deploymentId());
        fake.draftXml = DRAFT_XML;
        assertThatThrownBy(() -> fake.service()
                .evaluateDeployedDecision("default", "loanDecision",
                        null, Map.of("salary", 1500)))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("deployed");
        assertThat(fake.executedVariables).isEmpty();
        assertThat(fake.deployments).isEmpty();
    }

    @Test
    void deployIfAbsentRepairsStaleExplicitCopyFromDeployedXml() {
        FakeDmn fake = new FakeDmn();
        String staleXml = dmnXml("salary", "number", "&gt;= 9999");
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.seedDeployed("default", staleXml);
        fake.draftXml = DRAFT_XML;
        fake.service().deployIfAbsent("default", "loanDecision");
        assertThat(fake.deployments).hasSize(1);
        assertThat(fake.deployments.get(0).tenant())
                .isEqualTo("default");
        assertThat(fake.deployments.get(0).xml())
                .isEqualTo(DEPLOYED_XML);
        assertThat(fake.byTenantKey.get("default|loanDecision").xml())
                .isEqualTo(DEPLOYED_XML);
    }

    @Test
    void deployIfAbsentMissingExplicitCopyGuard() {
        FakeDmn fake = new FakeDmn();
        fake.seedDeployed(null, DEPLOYED_XML);
        fake.draftXml = DRAFT_XML;
        fake.service().deployIfAbsent("default", "loanDecision");
        assertThat(fake.deployments).hasSize(1);
        assertThat(fake.deployments.get(0).xml())
                .isEqualTo(DEPLOYED_XML);
    }

    @Test
    void compilerRewritesProcessRefExpressionForEngine() {
        // Engine CMMN không resolve processRef="${...}" (literal key
        // lookup, live probe dev2 30a start 422): shape engine đọc là
        // child processRefExpression, compiler rewrite như sr kind.
        String xml = "<cmmn:definitions "
                + "xmlns:cmmn=\"http://www.omg.org/spec/CMMN/20151109/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/cmmn\" id=\"Defs\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<cmmn:case id=\"c1\"><cmmn:casePlanModel id=\"plan\">"
                + "<cmmn:planItem id=\"pi1\" definitionRef=\"t1\"/>"
                + "<cmmn:processTask id=\"t1\" "
                + "flowable:processRef=\"${childKey}\"/>"
                + "</cmmn:casePlanModel></cmmn:case></cmmn:definitions>";
        String compiled = new ModelTypeTaskCompiler().compile(xml,
                "tenant-b");
        assertThat(compiled).contains("processRefExpression")
                .contains("${childKey}")
                .doesNotContain("processRef=\"${childKey}\"");
    }

    @Test
    void ensurerEnsuresDecisionTableFieldDmn() {
        // REG2 guard live: dmnTask field loanDecision valid/deploy
        // nhưng start 422 khi DMN chưa deploy — ensurer phải
        // deployIfAbsent DMN table như decision service (IDREF19).
        var decisions = mock(com.example.spike.decisionservice
                .infrastructure.persistence
                .DecisionServiceDefinitionRepository.class);
        var definitions = mock(com.example.spike.engineshared.api.EngineDefinitionReader.class);
        when(definitions
                .latestReferenceRow(
                        anyString(), anyString(), anyString()))
                .thenReturn(java.util.Optional.of(new EngineDefinitionReader.ReferenceRow("dmn", "loanDecision", 1, null, null)));
        DmnRuntimeService dmnRuntime = mock(DmnRuntimeService.class);
        var ensurer = new ReferencedDecisionDmnEnsurer(
                Step7cDevAFakes.decisionServiceCatalog(decisions),
                definitions, dmnRuntime,
                mock(com.example.spike.engineshared.api.SrReferenceResolverPort.class));
        ensurer.ensureForXmlTracked("default", bpmnXml(flow(dmnFieldTask(
                "loanDecision", "decisionKey=\"loanDecision\""))));
        org.mockito.Mockito.verify(dmnRuntime)
                .deployIfAbsentTracked("default", "loanDecision");
        org.mockito.Mockito.verify(dmnRuntime,
                org.mockito.Mockito.never())
                .deploy(anyString(), anyString());
    }
}
