package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.example.spike.design.application.AppPackageService;

/**
 * Parity-ledger backend carry-overs 2026-12-24: GEN-W1B-2 (variables
 * outside the form on complete), W2-GEN-2 (businessKey on start),
 * W2-FORMPAGE-RUNTIME11-PASSWORD (password read surfaces + submission
 * audit storage), GF-6 (parallel package deploy idempotency).
 */
@SpringBootTest
class ParityBackendCarryover20261224Test {

    private static final String GROUPS =
            "access-forms,access-modeling-write,access-design";
    private static final String SECRET = "s3cr3t-pin-9876";

    @Autowired private WebApplicationContext context;
    @Autowired private RepositoryService repositoryService;
    @Autowired private RuntimeService runtimeService;
    @Autowired private TaskService taskService;
    @Autowired private CmmnRuntimeService cmmnRuntimeService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AppPackageService packages;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(
            B builder, String tenant) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant)
                .header("X-Groups", GROUPS);
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder builder,
            String tenant, String body) throws Exception {
        var request = as(builder, tenant);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        String text = mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return text.isBlank() ? mapper.createObjectNode()
                : mapper.readTree(text);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void completeKeepsNonFormVariablesAndPasswordIsMaskedOnReads()
            throws Exception {
        String formKey = "carryForm" + suffix();
        String processKey = "carryProc" + suffix();
        ok(post("/api/forms"), "default", """
                {"key":"%s","name":"Carry form","components":[
                  {"id":"a","type":"text","variable":"applicant",
                   "required":true},
                  {"id":"b","type":"password","variable":"pinCode",
                   "required":true}],
                 "outcomes":[{"value":"approve","primary":true}]}
                """.formatted(formKey));
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                    xmlns:flowable="http://flowable.org/bpmn"
                    targetNamespace="http://example.com/carry">
                  <process id="%s" name="Carry" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review"
                        flowable:assignee="olivia"
                        flowable:formKey="%s"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="next"/>
                    <userTask id="next" name="Next"
                        flowable:assignee="olivia"/>
                    <sequenceFlow id="f3" sourceRef="next" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processKey, formKey);
        repositoryService.createDeployment()
                .addString(processKey + ".bpmn20.xml", xml).deploy();
        String instanceId = runtimeService
                .startProcessInstanceByKey(processKey).getId();
        String taskId = taskService.createTaskQuery()
                .processInstanceId(instanceId).singleResult().getId();

        // Save draft: response read-back and task detail must not echo
        // the password value, even though its variable name (pinCode)
        // does not contain a secret-looking keyword.
        JsonNode saved = ok(post("/api/work/tasks/" + taskId + "/actions"),
                "default",
                "{\"action\":\"save\",\"variables\":{\"applicant\":\"Lan\","
                        + "\"pinCode\":\"" + SECRET + "\"}}");
        assertThat(saved.toString()).doesNotContain(SECRET);
        JsonNode detail = ok(get("/api/work/tasks/" + taskId),
                "default", null);
        assertThat(detail.toString()).doesNotContain(SECRET);

        // Complete with a routing variable that is not on the form:
        // it must reach the process, not be silently dropped, while
        // the password still completes the task.
        JsonNode completed = ok(
                post("/api/work/tasks/" + taskId + "/actions"), "default",
                "{\"action\":\"complete\",\"outcome\":\"approve\","
                        + "\"variables\":{\"applicant\":\"Lan\","
                        + "\"pinCode\":\"" + SECRET + "\","
                        + "\"routingTier\":\"gold\"}}");
        assertThat(completed.path("completed").asBoolean()).isTrue();
        assertThat(runtimeService.getVariables(instanceId))
                .containsEntry("routingTier", "gold")
                .containsEntry("applicant", "Lan");

        // Submission audit storage must not keep the plaintext either.
        List<String> stored = jdbc.queryForList(
                "select variables_json from form_submission"
                        + " where form_key = ?",
                String.class, formKey);
        assertThat(stored).isNotEmpty();
        assertThat(String.join("\n", stored)).doesNotContain(SECRET);
    }

    @Test
    void startStoresBusinessKeyForProcessAndCase() throws Exception {
        String processKeyValue = "BK-PROC-" + suffix();
        JsonNode process = ok(post(
                "/api/work/definitions/process/loanApprovalSample/start"),
                "default",
                "{\"businessKey\":\"" + processKeyValue
                        + "\",\"variables\":{\"outcome\":\"approve\"}}");
        String processInstanceId =
                process.path("processInstanceId").asString();
        assertThat(process.path("businessKey").asString())
                .isEqualTo(processKeyValue);
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId).singleResult()
                .getBusinessKey()).isEqualTo(processKeyValue);

        String caseKeyValue = "BK-CASE-" + suffix();
        JsonNode caseStarted = ok(post(
                "/api/work/definitions/case/loanCaseSample/start"),
                "default",
                "{\"businessKey\":\"" + caseKeyValue
                        + "\",\"variables\":{\"applicant\":\"Lan\"}}");
        String caseInstanceId = caseStarted.path("caseInstanceId").asString();
        assertThat(caseStarted.path("businessKey").asString())
                .isEqualTo(caseKeyValue);
        assertThat(cmmnRuntimeService.createCaseInstanceQuery()
                .caseInstanceId(caseInstanceId).singleResult()
                .getBusinessKey()).isEqualTo(caseKeyValue);

        // The variables.businessKey spelling keeps working too.
        String varsKeyValue = "BK-VARS-" + suffix();
        JsonNode viaVars = ok(post(
                "/api/work/definitions/process/loanApprovalSample/start"),
                "default",
                "{\"variables\":{\"outcome\":\"approve\","
                        + "\"businessKey\":\"" + varsKeyValue + "\"}}");
        assertThat(runtimeService.createProcessInstanceQuery()
                .processInstanceId(
                        viaVars.path("processInstanceId").asString())
                .singleResult().getBusinessKey())
                .isEqualTo(varsKeyValue);
    }

    @Test
    void parallelPackageDeployOfSameContentIsIdempotent()
            throws Exception {
        String tenant = "carry-pkg-" + suffix();
        ok(post("/api/design/workspaces"), tenant,
                "{\"key\":\"ws\",\"name\":\"WS\"}");
        ok(post("/api/design/apps"), tenant,
                "{\"key\":\"appOne\",\"name\":\"App One\","
                        + "\"workspaceKey\":\"ws\"}");
        ok(post("/api/pages"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"pageOne\",\"components\":"
                        + "[{\"id\":\"t\",\"type\":\"datatable\","
                        + "\"label\":\"T\",\"datasource\":{\"type\":"
                        + "\"static\",\"options\":[{\"name\":\"row-a\"}]},"
                        + "\"columns\":[{\"field\":\"name\","
                        + "\"label\":\"Name\"}]}]}");
        ok(post("/api/design/models"), tenant,
                "{\"key\":\"pageOne\",\"name\":\"Page One\","
                        + "\"type\":\"page\",\"expectedVersion\":1,"
                        + "\"workspaceKey\":\"ws\",\"appKey\":\"appOne\","
                        + "\"refKey\":\"pageOne\"}");

        List<Callable<Map<String, Object>>> calls = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            calls.add(() -> packages.deploy(tenant, "appOne", "ws",
                    "admin"));
        }
        List<Object> versions = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var future : pool.invokeAll(calls)) {
                Map<String, Object> view = future.get();
                assertThat(view.get("status")).isEqualTo("DEPLOYED");
                versions.add(view.get("version"));
            }
        }
        assertThat(versions).containsExactly(1, 1, 1, 1);
        Integer rows = jdbc.queryForObject(
                "select count(*) from design_package where tenant_id = ?",
                Integer.class, tenant);
        assertThat(rows).isEqualTo(1);
    }
}
