package com.example.spike.dmn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.application.ModelingDefinitionService;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordCommands;
import com.example.spike.recordstore.api.RecordStore;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.flowable.dmn.engine.DmnEngineConfiguration;
import org.flowable.engine.RuntimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.ObjectMapper;

/**
 * Lát C core generic (ADR-0010): DMN engine-native qua BPMN
 * businessRuleTask và CMMN decisionTask nạp sr:recordField từ
 * bản ghi thật của đúng tenant (caller cấp amount=1, bản ghi
 * total=250 nên APPROVE mới là bằng chứng binding chạy); bản
 * ghi tenant khác/không tồn tại/thiếu biến mã đều chặn 422
 * cùng mã, không lộ mã bản ghi hay tenant trong thông điệp.
 * Kho bản ghi thật cần PostgreSQL nên gate PG_TEST_URL như
 * SlaPendingSignalRacePgTest; executor logic có unit test
 * always-on riêng.
 */
@SpringBootTest(properties = {
        "spring.profiles.active=dev,postgres",
        "spike.form.files.directory=target/test-content-files-dmn-native"})
@EnabledIfEnvironmentVariable(named = "PG_TEST_URL", matches = ".+")
class DmnNativeRecordFieldBindingTest {

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> System.getenv("PG_TEST_URL"));
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("PG_TEST_USER",
                        "postgres"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault(
                        "PG_TEST_PASSWORD", ""));
    }

    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired private WebApplicationContext context;
    @Autowired private ModelingDefinitionService definitions;
    @Autowired private RecordDefinitionService recordDefinitions;
    @Autowired private RecordStore recordStore;
    @Autowired private RuntimeService runtimeService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .build();
    }

    private MvcResult httpPost(String tenant, String path,
                               String body) throws Exception {
        var request = post(path)
                .header("X-User", "alice")
                .header("X-Tenant", tenant)
                .header("X-Groups",
                        "access-modeling-write,access-design,"
                                + "access-work,admin");
        if (body != null) {
            request = request
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return mockMvc.perform(request).andReturn();
    }

    private UUID createOrder(String tenant, String typeKey) {
        FieldDef total = new FieldDef("total", "decimal", null,
                false, false, false, false, false, null, null,
                null, null, null, null, null, null, null, null,
                false, false, null, null);
        recordDefinitions.saveDraft(tenant, "alice",
                new RecordTypeDefinition(tenant, typeKey, 0,
                        RecordTypeDefinition.DefinitionStatus.DRAFT,
                        null, List.of(total), List.of(), "open",
                        null, Map.of()));
        recordDefinitions.publish(tenant, "alice", typeKey);
        ActorContext actor = new ActorContext(tenant, "alice",
                Set.of("admin"), ActorContext.Source.API);
        return recordStore.create(actor,
                new RecordCommands.CreateRecordCommand(typeKey,
                        null, null, null, null,
                        Map.of("total", "250"))).id();
    }

    private void saveDmn(String tenant, String dmnKey,
                         String typeKey) throws Exception {
        String content = """
                {"hitPolicy":"FIRST",
                 "inputs":[{"id":"in_amount","label":"Amount",
                   "expression":"amount","typeRef":"number",
                   "recordType":"%s","recordIdVariable":"orderId",
                   "recordField":"total"}],
                 "outputs":[
                   {"id":"out_approved","label":"Approved",
                    "name":"approved","typeRef":"boolean"},
                   {"id":"out_decision","label":"Decision",
                    "name":"decision","typeRef":"string"}],
                 "rules":[
                   {"id":"r1","inputEntries":["> 100"],
                    "outputEntries":["true","\\"APPROVE\\""]},
                   {"id":"r2","inputEntries":["-"],
                    "outputEntries":["false",
                      "\\"MANUAL_REVIEW\\""]}]}
                """.formatted(typeKey);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="defs" name="d"
                    namespace="http://flowable.org/dmn">
                  <decision id="%s" name="Approve">
                    <decisionTable id="t" hitPolicy="FIRST">
                      <input id="in_amount" label="Amount">
                        <extensionElements>
                          <sr:recordField typeKey="%s"
                            recordIdVariable="orderId"
                            field="total"/>
                        </extensionElements>
                        <inputExpression id="in_amount_e"
                            typeRef="number">
                          <text>amount</text>
                        </inputExpression>
                      </input>
                      <output id="out_approved" name="approved"
                          typeRef="boolean"/>
                      <output id="out_decision" name="decision"
                          typeRef="string"/>
                      <rule id="r1">
                        <inputEntry id="r1i">
                          <text>&gt; 100</text>
                        </inputEntry>
                        <outputEntry id="r1o"><text>true</text></outputEntry>
                        <outputEntry id="r1o2"><text>"APPROVE"</text></outputEntry>
                      </rule>
                      <rule id="r2">
                        <inputEntry id="r2i"><text>-</text></inputEntry>
                        <outputEntry id="r2o"><text>false</text></outputEntry>
                        <outputEntry id="r2o2"><text>"MANUAL_REVIEW"</text></outputEntry>
                      </rule>
                    </decisionTable>
                  </decision>
                </definitions>
                """.formatted(dmnKey, typeKey);
        definitions.save(tenant, EngineModelTypes.DMN, dmnKey,
                dmnKey, mapper.readTree(content), xml);
        MvcResult deploy = httpPost(tenant,
                "/api/modeling/definitions/dmn/" + dmnKey
                        + "/deploy", null);
        assertThat(deploy.getResponse().getStatus())
                .as("dmn deploy body=%s",
                        deploy.getResponse()
                                .getContentAsString())
                .isEqualTo(200);
    }

    private void saveProcess(String tenant, String processKey,
                             String dmnKey) throws Exception {
        String content = """
                {"nodes":[
                  {"id":"start","type":"startEvent","label":"Start",
                   "x":80,"y":100,"props":{}},
                  {"id":"decide","type":"businessRuleTask",
                   "label":"Decide","x":240,"y":100,
                   "props":{"decisionKey":"%s"}},
                  {"id":"review","type":"userTask","label":"Review",
                   "x":420,"y":100,"props":{"assignee":"alice"}},
                  {"id":"end","type":"endEvent","label":"Done",
                   "x":580,"y":100,"props":{}}],
                 "edges":[
                  {"id":"f1","source":"start","target":"decide"},
                  {"id":"f2","source":"decide","target":"review"},
                  {"id":"f3","source":"review","target":"end"}]}
                """.formatted(dmnKey);
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    id="Definitions_%s"
                    targetNamespace="http://orchestrate.example/bpmn">
                  <process id="%s" name="P" isExecutable="true">
                    <startEvent id="start" name="Start"/>
                    <businessRuleTask id="decide" name="Decide"
                        implementation="%s">
                      <extensionElements>
                        <sr:reference decisionKey="%s"/>
                      </extensionElements>
                    </businessRuleTask>
                    <userTask id="review" name="Review"
                        flowable:assignee="alice"/>
                    <endEvent id="end" name="Done"/>
                    <sequenceFlow id="f1" sourceRef="start"
                        targetRef="decide"/>
                    <sequenceFlow id="f2" sourceRef="decide"
                        targetRef="review"/>
                    <sequenceFlow id="f3" sourceRef="review"
                        targetRef="end"/>
                  </process>
                </definitions>
                """.formatted(processKey, processKey, dmnKey,
                dmnKey);
        definitions.save(tenant, EngineModelTypes.BPMN,
                processKey, processKey, mapper.readTree(content),
                xml);
        MvcResult deploy = httpPost(tenant,
                "/api/modeling/definitions/bpmn/" + processKey
                        + "/deploy", null);
        assertThat(deploy.getResponse().getStatus())
                .as("bpmn deploy body=%s",
                        deploy.getResponse()
                                .getContentAsString())
                .isEqualTo(200);
    }

    private void saveCase(String tenant, String caseKey,
                          String dmnKey) throws Exception {
        String content = """
                {"nodes":[
                  {"id":"decide","type":"decisionTask","label":"D",
                   "x":100,"y":100,"props":{"decisionKey":"%s"}},
                  {"id":"main","type":"humanTask","label":"M",
                   "x":300,"y":100,"props":{"assignee":"alice"}}],
                 "edges":[],"sentries":[]}
                """.formatted(dmnKey);
        String xml = """
                <?xml version="1.0"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    targetNamespace="http://example.com/dmn-native">
                  <decision id="%s" name="%s" externalRef="%s"/>
                  <case id="%s" name="%s">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="pi_decide"
                          definitionRef="decide"/>
                      <planItem id="pi_main" definitionRef="main"/>
                      <decisionTask id="decide" name="D"
                          decisionRef="%s"
                          flowable:decisionTableReferenceKey="%s"/>
                      <humanTask id="main" name="M"
                          flowable:assignee="alice"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(dmnKey, dmnKey, dmnKey, caseKey,
                caseKey, dmnKey, dmnKey);
        definitions.save(tenant, EngineModelTypes.CMMN, caseKey,
                caseKey, mapper.readTree(content), xml);
        MvcResult deploy = httpPost(tenant,
                "/api/modeling/definitions/cmmn/" + caseKey
                        + "/deploy", null);
        assertThat(deploy.getResponse().getStatus())
                .as("cmmn deploy body=%s",
                        deploy.getResponse()
                                .getContentAsString())
                .isEqualTo(200);
    }

    @Test
    void bpmnBusinessRuleTaskLoadsRecordField() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String tenant = "dmn-native-a-" + suffix;
        String typeKey = "order" + suffix;
        String dmnKey = "approve" + suffix;
        String processKey = "proc" + suffix;
        UUID orderId = createOrder(tenant, typeKey);
        saveDmn(tenant, dmnKey, typeKey);
        saveProcess(tenant, processKey, dmnKey);
        MvcResult start = httpPost(tenant,
                "/api/modeling/definitions/bpmn/" + processKey
                        + "/start",
                "{\"variables\":{\"orderId\":\"" + orderId
                        + "\",\"amount\":1}}");
        String body = start.getResponse().getContentAsString();
        assertThat(start.getResponse().getStatus())
                .as("start body=%s", body).isEqualTo(200);
        String instanceId = mapper.readTree(body)
                .path("processInstanceId").asText();
        Map<String, Object> variables =
                runtimeService.getVariables(instanceId);
        assertThat(variables.get("decision"))
                .isEqualTo("APPROVE");
        assertThat(variables.get("approved")).isEqualTo(true);
    }

    @Test
    void cmmnDecisionTaskLoadsRecordField() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String tenant = "dmn-native-c-" + suffix;
        String typeKey = "order" + suffix;
        String dmnKey = "approve" + suffix;
        String caseKey = "case" + suffix;
        UUID orderId = createOrder(tenant, typeKey);
        saveDmn(tenant, dmnKey, typeKey);
        saveCase(tenant, caseKey, dmnKey);
        MvcResult start = httpPost(tenant,
                "/api/modeling/definitions/cmmn/" + caseKey
                        + "/start",
                "{\"variables\":{\"orderId\":\"" + orderId
                        + "\",\"amount\":1}}");
        String body = start.getResponse().getContentAsString();
        assertThat(start.getResponse().getStatus())
                .as("start body=%s", body).isEqualTo(200);
        String caseInstanceId = mapper.readTree(body)
                .path("caseInstanceId").asText();
        MvcResult view = mockMvc.perform(
                get("/api/modeling/cases/" + caseInstanceId
                        + "/view")
                        .header("X-User", "alice")
                        .header("X-Tenant", tenant)
                        .header("X-Groups",
                                "access-modeling-write,access-work"))
                .andReturn();
        String viewBody =
                view.getResponse().getContentAsString();
        assertThat(viewBody).contains("APPROVE");
        assertThat(viewBody).doesNotContain("MANUAL_REVIEW");
    }

    @Test
    void otherTenantMissingAndAbsentRecordBlockWithoutOracle()
            throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String tenantA = "dmn-native-a-" + suffix;
        String tenantB = "dmn-native-b-" + suffix;
        String typeKey = "order" + suffix;
        String dmnKey = "approve" + suffix;
        String processKey = "proc" + suffix;
        String caseKey = "case" + suffix;
        UUID orderId = createOrder(tenantA, typeKey);
        saveDmn(tenantA, dmnKey, typeKey);
        saveProcess(tenantA, processKey, dmnKey);
        saveCase(tenantA, caseKey, dmnKey);
        // Tenant B có cùng mô hình nhưng không có bản ghi.
        saveDmn(tenantB, dmnKey, typeKey);
        saveProcess(tenantB, processKey, dmnKey);
        saveCase(tenantB, caseKey, dmnKey);

        String vars = "{\"variables\":{\"orderId\":\"" + orderId
                + "\",\"amount\":999}}";
        MvcResult otherTenant = httpPost(tenantB,
                "/api/modeling/definitions/bpmn/" + processKey
                        + "/start", vars);
        String otherBody =
                otherTenant.getResponse().getContentAsString();
        assertThat(otherTenant.getResponse().getStatus())
                .as("other tenant body=%s", otherBody)
                .isEqualTo(422);
        // Đường start sanitize lỗi engine thành thông điệp
        // chung: không lộ mã bản ghi, tenant A hay mã nội bộ.
        assertThat(otherBody)
                .doesNotContain("RECORD_NOT_FOUND")
                .doesNotContain(orderId.toString())
                .doesNotContain(tenantA);

        MvcResult otherCase = httpPost(tenantB,
                "/api/modeling/definitions/cmmn/" + caseKey
                        + "/start", vars);
        assertThat(otherCase.getResponse().getStatus())
                .as("other tenant case body=%s",
                        otherCase.getResponse()
                                .getContentAsString())
                .isEqualTo(422);
        assertThat(otherCase.getResponse().getContentAsString())
                .doesNotContain(orderId.toString())
                .doesNotContain(tenantA);

        UUID absentId = UUID.randomUUID();
        MvcResult absent = httpPost(tenantA,
                "/api/modeling/definitions/bpmn/" + processKey
                        + "/start",
                "{\"variables\":{\"orderId\":\"" + absentId
                        + "\",\"amount\":999}}");
        String absentBody =
                absent.getResponse().getContentAsString();
        assertThat(absent.getResponse().getStatus())
                .as("absent body=%s", absentBody).isEqualTo(422);
        // Nguyên văn thông điệp như tenant khác: không oracle
        // phân biệt không tồn tại với của tenant khác.
        assertThat(absentBody).isEqualTo(otherBody);
        assertThat(absentBody)
                .doesNotContain(absentId.toString());

        MvcResult missingVar = httpPost(tenantA,
                "/api/modeling/definitions/bpmn/" + processKey
                        + "/start",
                "{\"variables\":{\"amount\":999}}");
        assertThat(missingVar.getResponse().getStatus())
                .as("missing var body=%s",
                        missingVar.getResponse()
                                .getContentAsString())
                .isEqualTo(422);
        assertThat(missingVar.getResponse()
                .getContentAsString()).isEqualTo(otherBody);
    }
}
