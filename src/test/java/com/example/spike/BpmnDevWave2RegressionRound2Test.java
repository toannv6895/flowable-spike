package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.spike.modeling.domain.ModelingSeedDefinitions;
import com.example.spike.platform.api.ApiErrorHandler;
import org.flowable.common.engine.api.FlowableException;
import org.flowable.engine.TaskService;
import org.flowable.engine.delegate.BpmnError;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-2 BPMN dev regression round 2:
 * bpmn-regression-runtime-1 (complete approve without customerId
 * answered 500 INTERNAL_ERROR instead of a clean input error) and
 * bpmn-regression-ui-2 (editor Validate reported valid on a stored
 * content/XML divergence that Deploy blocked; the editor now
 * validates the stored pair for a clean saved model, so the stored
 * validate verdict asserted here is the one the UI shows).
 */
@SpringBootTest
class BpmnDevWave2RegressionRound2Test {

    private static final String BASE = "/api/modeling/definitions";

    @Autowired private WebApplicationContext context;
    @Autowired private TaskService taskService;
    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private MockHttpServletRequestBuilder as(
            MockHttpServletRequestBuilder request) {
        return request.header("X-User", "olivia")
                .header("X-Tenant", "default")
                .header("X-Groups",
                        "admin,access-forms,access-design,"
                                + "access-modeling-write")
                .contentType(MediaType.APPLICATION_JSON);
    }

    @Test
    void completeApproveWithoutCustomerIdIsClean400AndTaskStaysOpen()
            throws Exception {
        MvcResult started = mockMvc.perform(as(post(
                        BASE + "/bpmn/loanApproval/start"))
                        .content("{\"variables\":{}}"))
                .andExpect(status().isOk()).andReturn();
        String pid = mapper.readTree(
                        started.getResponse().getContentAsString())
                .path("processInstanceId").asString();
        var task = taskService.createTaskQuery()
                .processInstanceId(pid).singleResult();
        assertThat(task).isNotNull();

        mockMvc.perform(as(post("/api/modeling/tasks/" + task.getId()
                        + "/complete"))
                        .content("{\"variables\":"
                                + "{\"outcome\":\"approve\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("INPUT_REQUIRED"))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.allOf(
                                org.hamcrest.Matchers
                                        .containsString("required value"),
                                org.hamcrest.Matchers.not(
                                        org.hamcrest.Matchers
                                                .containsString(
                                                        "INPUT_REQUIRED")),
                                org.hamcrest.Matchers.not(
                                        org.hamcrest.Matchers
                                                .containsString(
                                                        "Something went"
                                                                + " wrong")))));

        // Transaction rolled back: the task is still open (§7.2).
        assertThat(taskService.createTaskQuery().taskId(task.getId())
                .singleResult()).isNotNull();
    }

    @Test
    void uncaughtServiceAndBusinessErrorsAreClean422Not500() {
        var handler = new ApiErrorHandler();
        var serviceFailed = handler.engine(new FlowableException(
                "wrapped", new BpmnError("SERVICE_CALL_FAILED",
                        "No catching boundary event found")));
        assertThat(serviceFailed.getStatusCode().value()).isEqualTo(422);
        assertThat(serviceFailed.getBody())
                .containsEntry("errorCode", "SERVICE_CALL_FAILED");
        assertThat(String.valueOf(
                serviceFailed.getBody().get("message")))
                .doesNotContain("SERVICE_CALL_FAILED")
                .contains("service call");

        var business = handler.engine(
                new BpmnError("CREDIT_REJECTED", "no catcher"));
        assertThat(business.getStatusCode().value()).isEqualTo(422);
        assertThat(String.valueOf(business.getBody().get("message")))
                .doesNotContain("CREDIT_REJECTED");

        var inputType = handler.engine(
                new BpmnError("INPUT_TYPE_INVALID", "no catcher"));
        assertThat(inputType.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void storedValidateVerdictMatchesDeployOnDivergedModel()
            throws Exception {
        String key = "armyBpmnDevSvcGhost" + System.nanoTime();
        // Diagram keeps the service reference; stored XML loses the
        // sr:service extension (QA svcGhost shape).
        String xml = ModelingSeedDefinitions.BPMN_XML
                .replace("loanApproval", key)
                .replaceAll("(?s)<extensionElements>\\s*<sr:service"
                        + ".*?</extensionElements>", "");
        String body = "{\"type\":\"bpmn\",\"key\":\"" + key
                + "\",\"name\":\"" + key + "\",\"content\":"
                + ModelingSeedDefinitions.BPMN_CONTENT + ",\"xml\":"
                + mapper.writeValueAsString(xml) + "}";
        mockMvc.perform(as(post(BASE)).content(body))
                .andExpect(status().isOk());

        // Empty payload = stored pair, the verdict the editor now
        // shows for a clean saved model.
        mockMvc.perform(as(post(BASE + "/bpmn/" + key + "/validate"))
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false));

        mockMvc.perform(as(post(BASE + "/bpmn/" + key + "/deploy"))
                        .content("{}"))
                .andExpect(status().isUnprocessableEntity());
    }
}
