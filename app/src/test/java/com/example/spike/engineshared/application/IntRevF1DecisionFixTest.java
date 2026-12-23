package com.example.spike.engineshared.application;

import com.example.spike.cmmn.application.CmmnDeployCompiler;

import com.example.spike.engineshared.api.ModelElementCatalog;

import com.example.spike.cmmn.application.CmmnXmlSchemaChecker;
import com.example.spike.engineshared.api.XmlDom;
import com.example.spike.engineshared.api.XmlInspector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.EngineModelTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * INT-REV-RUNTIME-1 reopen (QA1 + QA2 phiếu 1/2): direct
 * decisionTask validate xanh + deploy 200 nhưng start đích thật
 * 422 "decisionKey is null" — plain shape không khai báo
 * {@code <decision>} (QA1) và expression mọi shape (QA2, gồm
 * khai báo editor {@code <decision id="${decVar}">} invalid
 * NCName). Engine CMMN chỉ đọc plain {@code decisionRef} trỏ
 * khai báo {@code <decision externalRef=key>} hoặc child
 * {@code decisionRefExpression}; compiler phải dịch governing
 * key (plain/flowable/expression) sang đúng shape đó.
 * Kèm INT-REV-QA2-1: schema line/column trỏ đúng attr vi phạm.
 */
@SpringBootTest(properties =
        "spike.form.files.directory=target/test-content-files-intrev-f1")
class IntRevF1DecisionFixTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired private WebApplicationContext context;
    @Autowired private ModelingDefinitionService definitions;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private static String caseXml(String caseKey, String declarations,
            String decisionTask) {
        return """
                <?xml version="1.0"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    targetNamespace="http://example.com/intrevf1">
                  %s
                  <case id="%s" name="%s">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="pi_decide" definitionRef="decide"/>
                      <planItem id="pi_main" definitionRef="main"/>
                      %s
                      <humanTask id="main" name="M"
                          flowable:assignee="olivia"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(declarations, caseKey, caseKey,
                decisionTask);
    }

    // ---------- compiler: plain shapes ----------

    @Test
    void plainNoDeclarationCompilesToEngineShape() {
        // QA1 shape: plain decisionRef + decisionTableReferenceKey,
        // không khai báo <decision> — start 422 decisionKey null.
        String compiled = new ModelTypeTaskCompiler().compile(caseXml(
                "c1", "",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " decisionRef=\"loanDecision\""
                        + " decisionTableReferenceKey=\"loanDecision\"/>"));
        assertThat(compiled)
                .contains("decisionRef=\"loanDecision\"")
                .contains("externalRef=\"loanDecision\"")
                .doesNotContain("flowable:decisionRef")
                .doesNotContain("decisionTableReferenceKey");
    }

    @Test
    void plainEditorShapeKeepsDeclarationAndPlainRef() {
        // Editor shape: plain decisionRef + flowable table key +
        // khai báo <decision id externalRef> (QA2 control 200 —
        // compiler không được phá shape đang chạy).
        String compiled = new ModelTypeTaskCompiler().compile(caseXml(
                "c1",
                "<decision id=\"loanDecision\" name=\"loanDecision\""
                        + " externalRef=\"loanDecision\"/>",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " decisionRef=\"loanDecision\""
                        + " flowable:decisionTableReferenceKey="
                        + "\"loanDecision\"/>"));
        assertThat(compiled)
                .contains("decisionRef=\"loanDecision\"")
                .contains("externalRef=\"loanDecision\"")
                .doesNotContain("flowable:decisionRef")
                .doesNotContain("decisionTableReferenceKey");
    }

    @Test
    void plainFlowableOnlyCompilesToEngineShape() {
        String compiled = new ModelTypeTaskCompiler().compile(caseXml(
                "c1", "",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " flowable:decisionRef=\"loanDecision\"/>"));
        assertThat(compiled)
                .contains("decisionRef=\"loanDecision\"")
                .contains("externalRef=\"loanDecision\"")
                .doesNotContain("flowable:decisionRef");
    }

    @Test
    void nativeDeclarationExternalRefIsGoverningKey() throws Exception {
        // decisionRef trỏ id khai báo, externalRef mới là DMN key
        // engine chạy — governing/extractor phải đọc externalRef.
        String xml = caseXml("c1",
                "<decision id=\"dec1\" name=\"Dec\""
                        + " externalRef=\"loanDecision\"/>",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " decisionRef=\"dec1\"/>");
        var element = XmlDom.elements(XmlDom.parse(xml),
                "decisionTask").get(0);
        assertThat(ModelElementCatalog.decisionReference(element)
                .governingTableKey()).isEqualTo("loanDecision");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled)
                .contains("externalRef=\"loanDecision\"");
    }

    // ---------- compiler: expression shapes ----------

    @Test
    void expressionEditorDeclarationCompilesToRefExpression() {
        // QA2 editor shape: khai báo id="${decVar}" invalid NCName
        // deploy 422; compiler bỏ khai báo, sinh decisionRefExpression.
        String xml = caseXml("c1",
                "<decision id=\"${decVar}\" name=\"${decVar}\""
                        + " externalRef=\"${decVar}\"/>",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " decisionRef=\"${decVar}\""
                        + " decisionTableReferenceKey=\"${decVar}\"/>");
        String compiled = new ModelTypeTaskCompiler().compile(xml);
        assertThat(compiled)
                .contains("<decisionRefExpression>${decVar}"
                        + "</decisionRefExpression>")
                .doesNotContain("<decision ")
                .doesNotContain("decisionRef=\"")
                .doesNotContain("decisionTableReferenceKey");
        // Validate/schema nhất quán: compiled qua XSD, schema gate
        // không chặn NCName của khai báo editor.
        assertThat(new CmmnXmlSchemaChecker(CmmnDeployCompiler.createDefault(new ModelTypeTaskCompiler())).schemaProblem(xml))
                .isEmpty();
    }

    @Test
    void expressionNoDeclarationCompilesToRefExpression() {
        String compiled = new ModelTypeTaskCompiler().compile(caseXml(
                "c1", "",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " flowable:decisionRef=\"${decVar}\"/>"));
        assertThat(compiled)
                .contains("<decisionRefExpression>${decVar}"
                        + "</decisionRefExpression>")
                .doesNotContain("decisionRef=\"");
    }

    @Test
    void nativeRefExpressionChildIsGoverning() throws Exception {
        String xml = caseXml("c1", "",
                "<decisionTask id=\"decide\" name=\"D\">"
                        + "<decisionRefExpression>${decVar}"
                        + "</decisionRefExpression></decisionTask>");
        var element = XmlDom.elements(XmlDom.parse(xml),
                "decisionTask").get(0);
        assertThat(ModelElementCatalog.decisionReference(element)
                .governingTableKey()).isEqualTo("${decVar}");
        assertThat(new XmlInspector().cmmnExternalReferences(xml))
                .anyMatch(ref -> "decision".equals(ref.kind())
                        && "${decVar}".equals(ref.reference()));
    }

    // ---------- INT-REV-QA2-1: schema position ----------

    @Test
    void schemaPositionPointsAtOffendingAttribute() {
        String xml = """
                <?xml version="1.0"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    targetNamespace="http://example.com/intrevf1">
                  <case id="c1" name="c1">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="pi_main" definitionRef="main"/>
                      <humanTask id="main" name="M" formKey="f1"/>
                      <planItem id="pi_bad" definitionRef="main" formKey="f2"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """;
        var problem = new CmmnXmlSchemaChecker(CmmnDeployCompiler.createDefault(new ModelTypeTaskCompiler())).schemaProblem(xml);
        assertThat(problem).isPresent();
        // formKey sai ở dòng 9 (planItem), không phải dòng 8 hợp lệ.
        assertThat(problem.get()).contains("line 9")
                .contains("'formKey'")
                .contains("'planItem'");
    }

    // ---------- live HTTP: plain + expression, real + ghost ----

    private MvcResult httpPost(String tenant, String path, String body)
            throws Exception {
        var request = post(path)
                .header("X-User", "olivia")
                .header("X-Tenant", tenant)
                .header("X-Groups",
                        "access-modeling-write,access-design,access-work");
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return mockMvc.perform(request).andReturn();
    }

    private void saveDecisionCase(String tenant, String caseKey,
            String dmnKey, String decisionKeyProp, String xml)
            throws Exception {
        definitions.save(tenant, EngineModelTypes.DMN, dmnKey, dmnKey,
                mapper.readTree(ModelingSeedDefinitions.DMN_CONTENT),
                ModelingSeedDefinitions.DMN_XML.replace("loanDecision",
                        dmnKey));
        String content = """
                {"nodes":[
                  {"id":"decide","type":"decisionTask","label":"D",
                   "x":100,"y":100,"props":{"decisionKey":"%s"}},
                  {"id":"main","type":"humanTask","label":"M",
                   "x":300,"y":100,"props":{"assignee":"olivia"}}],
                 "edges":[],"sentries":[]}
                """.formatted(decisionKeyProp);
        definitions.save(tenant, EngineModelTypes.CMMN, caseKey, caseKey,
                mapper.readTree(content), xml);
    }

    private String startAndView(String tenant, String caseKey,
            String variables) throws Exception {
        MvcResult start = httpPost(tenant,
                "/api/modeling/definitions/cmmn/" + caseKey + "/start",
                "{\"variables\":" + variables + "}");
        String body = start.getResponse().getContentAsString();
        assertThat(start.getResponse().getStatus())
                .as("start %s body=%s", caseKey, body).isEqualTo(200);
        String caseInstanceId = mapper.readTree(body)
                .path("caseInstanceId").asText();
        assertThat(caseInstanceId).isNotBlank();
        MvcResult view = mockMvc.perform(
                get("/api/modeling/cases/" + caseInstanceId + "/view")
                        .header("X-User", "olivia")
                        .header("X-Tenant", tenant)
                        .header("X-Groups",
                                "access-modeling-write,access-work"))
                .andReturn();
        return view.getResponse().getContentAsString();
    }

    @Test
    void httpPlainNoDeclarationStartReal() throws Exception {
        // QA1 plain shape live: deploy 200, start đích thật 200.
        String tenant = "f1-plain-" + System.nanoTime();
        String suffix = String.valueOf(System.nanoTime());
        String dmnKey = "f1Dec" + suffix;
        String caseKey = "f1Case" + suffix;
        saveDecisionCase(tenant, caseKey, dmnKey, dmnKey, caseXml(
                caseKey, "",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " decisionRef=\"" + dmnKey + "\""
                        + " decisionTableReferenceKey=\"" + dmnKey
                        + "\"/>"));
        assertThat(httpPost(tenant,
                "/api/modeling/definitions/dmn/" + dmnKey + "/deploy",
                null).getResponse().getStatus()).isEqualTo(200);
        assertThat(httpPost(tenant,
                "/api/modeling/definitions/cmmn/" + caseKey + "/deploy",
                null).getResponse().getStatus()).isEqualTo(200);
        String view = startAndView(tenant, caseKey,
                "{\"salary\":2000,\"riskTier\":\"LOW\"}");
        assertThat(view).contains("APPROVE");
    }

    @Test
    void httpExpressionEditorShapeStartRealAndGhost()
            throws Exception {
        // QA2 editor shape live: khai báo NCName-invalid vẫn
        // deploy 200, start đích thật 200, ghost 422 nêu resolved.
        String tenant = "f1-expr-" + System.nanoTime();
        String suffix = String.valueOf(System.nanoTime());
        String dmnKey = "f1Dec" + suffix;
        String caseKey = "f1Case" + suffix;
        saveDecisionCase(tenant, caseKey, dmnKey, "${decVar}", caseXml(
                caseKey,
                "<decision id=\"${decVar}\" name=\"${decVar}\""
                        + " externalRef=\"${decVar}\"/>",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " decisionRef=\"${decVar}\""
                        + " decisionTableReferenceKey=\"${decVar}\"/>"));
        assertThat(httpPost(tenant,
                "/api/modeling/definitions/dmn/" + dmnKey + "/deploy",
                null).getResponse().getStatus()).isEqualTo(200);
        MvcResult deploy = httpPost(tenant,
                "/api/modeling/definitions/cmmn/" + caseKey + "/deploy",
                null);
        assertThat(deploy.getResponse().getStatus())
                .as("deploy body=%s",
                        deploy.getResponse().getContentAsString())
                .isEqualTo(200);
        MvcResult ghost = httpPost(tenant,
                "/api/modeling/definitions/cmmn/" + caseKey + "/start",
                "{\"variables\":{\"decVar\":\"ghostDecF1\","
                        + "\"salary\":2000,\"riskTier\":\"LOW\"}}");
        assertThat(ghost.getResponse().getStatus()).isEqualTo(422);
        assertThat(ghost.getResponse().getContentAsString())
                .contains("ghostDecF1")
                .doesNotContain("${decVar}");
        String view = startAndView(tenant, caseKey,
                "{\"decVar\":\"" + dmnKey
                        + "\",\"salary\":2000,\"riskTier\":\"LOW\"}");
        assertThat(view).contains("APPROVE");
    }

    @Test
    void httpExpressionNoDeclarationDefaultTenantStartReal()
            throws Exception {
        String tenant = "default";
        String suffix = String.valueOf(System.nanoTime());
        String dmnKey = "f1Dec" + suffix;
        String caseKey = "f1Case" + suffix;
        saveDecisionCase(tenant, caseKey, dmnKey, "${decVar}", caseXml(
                caseKey, "",
                "<decisionTask id=\"decide\" name=\"D\""
                        + " decisionRef=\"${decVar}\""
                        + " flowable:decisionTableReferenceKey="
                        + "\"${decVar}\"/>"));
        assertThat(httpPost(tenant,
                "/api/modeling/definitions/dmn/" + dmnKey + "/deploy",
                null).getResponse().getStatus()).isEqualTo(200);
        assertThat(httpPost(tenant,
                "/api/modeling/definitions/cmmn/" + caseKey + "/deploy",
                null).getResponse().getStatus()).isEqualTo(200);
        String view = startAndView(tenant, caseKey,
                "{\"decVar\":\"" + dmnKey
                        + "\",\"salary\":2000,\"riskTier\":\"LOW\"}");
        assertThat(view).contains("APPROVE");
    }
}
