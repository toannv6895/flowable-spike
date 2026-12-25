package com.example.spike;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Typed contract BPMN/CMMN/DMN (P1): input/output có kiểu,
 * version pin latest/version/deployment, breaking + impact,
 * cổng đọc/ghi và chéo tenant 404.
 */
@SpringBootTest(properties = {
        "spike.governance.legacy-app-owner=group:access-modeling-write",
        "spring.datasource.url=jdbc:h2:mem:typed-contract;DB_CLOSE_DELAY=-1"})
class TypedContractHttpTest {

    private static final String TENANT = "typed-contract-tenant";
    private static final String WRITE =
            "access-modeling-write,access-design";
    private static final String READ = "access-design";
    private static final String BASE = "/api/modeling/definitions";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;
    private String suffix;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        suffix = String.valueOf(System.nanoTime());
        saveModel("bpmn", "approve-" + suffix);
        saveModel("dmn", "price-" + suffix);
        saveModel("cmmn", "case-" + suffix);
    }

    private void saveModel(String type, String key) throws Exception {
        String content = switch (type) {
            case "dmn" -> "{\"hitPolicy\":\"FIRST\",\"inputs\":[],"
                    + "\"outputs\":[],\"rules\":[]}";
            case "cmmn" -> "{\"nodes\":[{\"id\":\"main\","
                    + "\"type\":\"humanTask\",\"props\":{"
                    + "\"assignee\":\"designer\"}}],\"edges\":[],"
                    + "\"sentries\":[]}";
            default -> "{\"nodes\":[{\"id\":\"s\","
                    + "\"type\":\"startEvent\",\"props\":{}},"
                    + "{\"id\":\"e\",\"type\":\"endEvent\","
                    + "\"props\":{}}],\"edges\":[{\"id\":\"f\","
                    + "\"source\":\"s\",\"target\":\"e\"}]}";
        };
        String xml = switch (type) {
            case "dmn" -> """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
                        id="definitions_%s" name="Price" namespace="http://flowable.org/dmn">
                      <inputData id="inputAmount" name="amount">
                        <variable id="inputAmount_var" name="amount" typeRef="number"/>
                      </inputData>
                      <decision id="%s" name="Price">
                        <informationRequirement id="req1">
                          <requiredInput href="#inputAmount"/>
                        </informationRequirement>
                        <decisionTable id="%sTable" hitPolicy="FIRST">
                          <input id="inAmount" label="Amount">
                            <inputExpression id="inAmountExpr" typeRef="number">
                              <text>amount</text>
                            </inputExpression>
                          </input>
                          <output id="outOk" label="Ok" name="ok" typeRef="boolean"/>
                          <rule id="r1">
                            <inputEntry id="e1"><text>-</text></inputEntry>
                            <outputEntry id="o1"><text>true</text></outputEntry>
                          </rule>
                        </decisionTable>
                      </decision>
                    </definitions>
                    """.formatted(key, key, key);
            case "cmmn" -> """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
                        xmlns:flowable="http://flowable.org/cmmn"
                        id="Defs" targetNamespace="http://example">
                      <cmmn:case id="%s" name="Case">
                        <cmmn:casePlanModel id="plan" name="Case" autoComplete="true">
                          <cmmn:planItem id="pi_main" definitionRef="main"/>
                          <cmmn:humanTask id="main" name="Main" flowable:assignee="designer"/>
                        </cmmn:casePlanModel>
                      </cmmn:case>
                    </cmmn:definitions>
                    """.formatted(key);
            default -> """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                        targetNamespace="http://example">
                      <process id="%s" isExecutable="true">
                        <startEvent id="s"/><endEvent id="e"/>
                        <sequenceFlow id="f" sourceRef="s" targetRef="e"/>
                      </process>
                    </definitions>
                    """.formatted(key);
        };
        String body = "{\"type\":\"" + type + "\",\"key\":\""
                + key + "\",\"name\":\"" + key + "\",\"content\":"
                + content + ",\"xml\":"
                + new tools.jackson.databind.ObjectMapper()
                        .writeValueAsString(xml) + "}";
        mockMvc.perform(post(BASE)
                        .header("X-User", "designer")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private String contractUrl(String type, String key) {
        return BASE + "/" + type + "/" + key + "/contract";
    }

    @Test
    void contractLifecycleBreakingPinImpact() throws Exception {
        String bpmn = "approve-" + suffix;
        String dmn = "price-" + suffix;
        // Chưa có hợp đồng: 404.
        mockMvc.perform(get(contractUrl("bpmn", bpmn))
                        .header("X-User", "reader")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", READ))
                .andExpect(status().isNotFound());
        // Reader không ghi được.
        mockMvc.perform(put(contractUrl("bpmn", bpmn))
                        .header("X-User", "reader")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", READ)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inputs\":[],\"outputs\":[]}"))
                .andExpect(status().isForbidden());
        // Ghi v1.
        mockMvc.perform(put(contractUrl("bpmn", bpmn))
                        .header("X-User", "designer")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"inputs":[
                                  {"name":"amount","type":"double","required":true},
                                  {"name":"note","type":"string","required":false}],
                                 "outputs":[
                                  {"name":"approved","type":"boolean","required":true}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contract.contractVersion")
                        .value(1))
                .andExpect(jsonPath("$.breaking").value(false));
        // Validate payload: thiếu bắt buộc + sai kiểu + trường lạ.
        mockMvc.perform(post(contractUrl("bpmn", bpmn) + "/validate")
                        .header("X-User", "reader")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", READ)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"direction":"input","values":
                                  {"note":123,"extra":"x"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.violations.length()").value(2))
                .andExpect(jsonPath("$.undeclared[0]").value("extra"));
        mockMvc.perform(post(contractUrl("bpmn", bpmn) + "/validate")
                        .header("X-User", "reader")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", READ)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"direction":"output","values":
                                  {"approved":true}}
                                """))
                .andExpect(jsonPath("$.valid").value(true));
        // Consumer DMN ghim deployment (ghim v1), CMMN theo latest.
        mockMvc.perform(post(contractUrl("bpmn", bpmn) + "/pins")
                        .header("X-User", "designer")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"consumerType\":\"dmn\","
                                + "\"consumerKey\":\"" + dmn + "\","
                                + "\"bindingMode\":\"deployment\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pinnedContractVersion")
                        .value(1));
        mockMvc.perform(post(contractUrl("bpmn", bpmn) + "/pins")
                        .header("X-User", "designer")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"consumerType\":\"cmmn\","
                                + "\"consumerKey\":\"case-" + suffix
                                + "\",\"bindingMode\":\"latest\"}"))
                .andExpect(status().isOk());
        // V2 breaking: đổi kiểu amount + xoá note.
        mockMvc.perform(put(contractUrl("bpmn", bpmn))
                        .header("X-User", "designer")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"inputs":[
                                  {"name":"amount","type":"string","required":true}],
                                 "outputs":[
                                  {"name":"approved","type":"boolean","required":true}],
                                 "expectedVersion":1}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contract.contractVersion")
                        .value(2))
                .andExpect(jsonPath("$.breaking").value(true));
        // Impact: cả consumer latest (breaking) và pin cũ đều chạm.
        mockMvc.perform(get(contractUrl("bpmn", bpmn) + "/impact")
                        .header("X-User", "reader")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", READ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.breaking").value(true))
                .andExpect(jsonPath("$.consumers.length()").value(2))
                .andExpect(jsonPath("$.affectedConsumers.length()")
                        .value(2));
        // Resolve pin v1: stale; latest: v2.
        mockMvc.perform(get(contractUrl("bpmn", bpmn)
                                + "/resolve?mode=version&pinnedVersion=1")
                        .header("X-User", "reader")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", READ))
                .andExpect(jsonPath("$.contractVersion").value(1))
                .andExpect(jsonPath("$.stale").value(true));
        mockMvc.perform(get(contractUrl("bpmn", bpmn)
                                + "/resolve?mode=latest")
                        .header("X-User", "reader")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", READ))
                .andExpect(jsonPath("$.contractVersion").value(2))
                .andExpect(jsonPath("$.stale").value(false));
        // expectedVersion lệch: 409. Chéo tenant: 404.
        mockMvc.perform(put(contractUrl("bpmn", bpmn))
                        .header("X-User", "designer")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inputs\":[],\"outputs\":[],"
                                + "\"expectedVersion\":99}"))
                .andExpect(status().isConflict());
        mockMvc.perform(get(contractUrl("bpmn", bpmn))
                        .header("X-User", "designer")
                        .header("X-Tenant", "other-tenant")
                        .header("X-Groups", WRITE))
                .andExpect(status().isNotFound());
        // Kiểu trường lạ: 400.
        mockMvc.perform(put(contractUrl("dmn", dmn))
                        .header("X-User", "designer")
                        .header("X-Tenant", TENANT)
                        .header("X-Groups", WRITE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"inputs":[{"name":"x","type":"uuid",
                                  "required":true}],"outputs":[]}
                                """))
                .andExpect(status().isBadRequest());
    }
}
