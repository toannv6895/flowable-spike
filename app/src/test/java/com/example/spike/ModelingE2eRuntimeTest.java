package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Regression tests from the BPMN/CMMN/DMN E2E sample run
 * (docs/modeling-e2e): DMN XML carrying a standard decisionService must
 * still evaluate by decision key, a groovy script task must run, and a
 * process waiting on a message catch must be correlatable via the API.
 */
@SpringBootTest
class ModelingE2eRuntimeTest {

    private static final String USER = "X-User";
    private static final String TENANT = "X-Tenant";
    private static final String GROUPS = "X-Groups";
    private static final String BASE = "/api/modeling/definitions";

    @Autowired private WebApplicationContext context;
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .defaultRequest(org.springframework.test.web.servlet.request
                        .MockMvcRequestBuilders.get("/")
                        .header("X-Groups", "access-modeling-write,access-design"))
                .build();
    }

    private MvcResult save(String type, String key, String content, String xml)
            throws Exception {
        String body = "{\"type\":\"" + type + "\",\"key\":\"" + key
                + "\",\"name\":\"" + key + "\",\"content\":" + content
                + ",\"xml\":" + objectMapper.writeValueAsString(xml) + "}";
        return mockMvc.perform(post(BASE).header(USER, "olivia")
                        .header(TENANT, "default")
                        .header(GROUPS, "admin,access-forms")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
    }

    @Test
    void dmnWithDecisionServiceEvaluatesByDecisionKey() throws Exception {
        String key = "e2eDecision" + System.nanoTime();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
                             id="definitions_%s" name="E2E" namespace="http://flowable.org/dmn">
                  <inputData id="inputSalary" name="salary">
                    <variable id="inputSalary_var" name="salary" typeRef="number"/>
                  </inputData>
                  <decisionService id="%s_service" name="E2E service">
                    <outputDecision href="#%s"/>
                    <inputData href="#inputSalary"/>
                  </decisionService>
                  <decision id="%s" name="E2E Decision">
                    <informationRequirement id="req1">
                      <requiredInput href="#inputSalary"/>
                    </informationRequirement>
                    <decisionTable id="%sTable" hitPolicy="FIRST">
                      <input id="inSalary" label="Salary">
                        <inputExpression id="inSalaryExpr" typeRef="number">
                          <text>salary</text>
                        </inputExpression>
                      </input>
                      <output id="outApproved" label="Approved" name="approved"
                              typeRef="boolean"/>
                      <rule id="r1">
                        <inputEntry id="e1"><text>&gt;= 1000</text></inputEntry>
                        <outputEntry id="o1"><text>true</text></outputEntry>
                      </rule>
                      <rule id="r2">
                        <inputEntry id="e2"><text>-</text></inputEntry>
                        <outputEntry id="o2"><text>false</text></outputEntry>
                      </rule>
                    </decisionTable>
                  </decision>
                </definitions>
                """.formatted(key, key, key, key, key);
        save("dmn", key, "{\"hitPolicy\":\"FIRST\",\"inputs\":[],\"outputs\":[],\"rules\":[]}",
                xml);
        mockMvc.perform(post(BASE + "/dmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin"))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/dmn/" + key + "/evaluate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":6000}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.approved").value(true));
        mockMvc.perform(post(BASE + "/dmn/" + key + "/evaluate")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":500}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.approved").value(false));
    }

    @Test
    void groovyScriptMessageCatchAndCompleteTaskRunEndToEnd() throws Exception {
        String key = "e2eProcess" + System.nanoTime();
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <message id="Message_done" name="doneMessage"/>
                  <process id="%s" name="E2E Process" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="calc"/>
                    <scriptTask id="calc" name="Calc" scriptFormat="groovy">
                      <script>execution.setVariable('score', salary / 100)</script>
                    </scriptTask>
                    <sequenceFlow id="f2" sourceRef="calc" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia"/>
                    <sequenceFlow id="f3" sourceRef="review" targetRef="waitDone"/>
                    <intermediateCatchEvent id="waitDone" name="Wait done">
                      <messageEventDefinition messageRef="Message_done"/>
                    </intermediateCatchEvent>
                    <sequenceFlow id="f4" sourceRef="waitDone" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(key);
        save("bpmn", key, "{\"nodes\":[],\"edges\":[]}", xml);
        mockMvc.perform(post(BASE + "/bpmn/" + key + "/deploy")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin"))
                .andExpect(status().isOk());
        MvcResult started = mockMvc.perform(post(BASE + "/bpmn/" + key + "/start")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"salary\":6000}}"))
                .andExpect(status().isOk()).andReturn();
        String pid = objectMapper
                .readTree(started.getResponse().getContentAsString())
                .path("processInstanceId").asString();
        assertThat(pid).isNotBlank();

        MvcResult tasks = mockMvc.perform(get("/api/work/tasks")
                        .param("assignee", "olivia")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin,access-forms"))
                .andExpect(status().isOk()).andReturn();
        String taskId = null;
        for (JsonNode item : objectMapper
                .readTree(tasks.getResponse().getContentAsString()).path("items")) {
            if (pid.equals(item.path("processInstanceId").asString())) {
                taskId = item.path("taskId").asString();
            }
        }
        assertThat(taskId).isNotBlank();

        // Correlating before the catch is reached is a clear 409.
        mockMvc.perform(post("/api/modeling/processes/" + pid + "/message")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"messageName\":\"doneMessage\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/modeling/tasks/" + taskId + "/complete")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completed").value(true));

        mockMvc.perform(post("/api/modeling/processes/" + pid + "/message")
                        .header(USER, "olivia").header(TENANT, "default")
                        .header(GROUPS, "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"messageName\":\"doneMessage\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processExists").value(false));
    }
}
