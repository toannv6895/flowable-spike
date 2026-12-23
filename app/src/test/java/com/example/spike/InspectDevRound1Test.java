package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Inspect dev round-1 regressions (wave1 vote): suspended variable
 * writes, breakpoint arrival, slash variable names, 404s, trigger
 * system-variable guard, pagination overflow, exact trigger target,
 * evaluate hardening, breakpoint audit/existence, truncation flags.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class InspectDevRound1Test {

    private static final String INSPECTOR = "access-inspect,approvers";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write,admin";

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "inspect-dev1-" + System.nanoTime();

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        saveDefinition("bpmn", "loanApproval",
                ModelingSeedDefinitions.BPMN_XML);
        saveDefinition("bpmn", "armySignal", signalXml("armySignal"));
        saveDefinition("bpmn", "armyParallel", parallelXml());
    }

    private static String signalXml(String key) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <signal id="Signal_go" name="armyGo"/>
                  <process id="%s" name="Army Signal" isExecutable="true">
                    <startEvent id="start" name="Start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="waitSignal"/>
                    <intermediateCatchEvent id="waitSignal" name="Wait signal">
                      <signalEventDefinition signalRef="Signal_go"/>
                    </intermediateCatchEvent>
                    <sequenceFlow id="f2" sourceRef="waitSignal" targetRef="afterTask"/>
                    <userTask id="afterTask" name="After signal" flowable:assignee="olivia"/>
                    <sequenceFlow id="f3" sourceRef="afterTask" targetRef="end"/>
                    <endEvent id="end" name="End"/>
                  </process>
                </definitions>
                """.formatted(key);
    }

    private static String parallelXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <signal id="Signal_a" name="armyA"/>
                  <signal id="Signal_b" name="armyB"/>
                  <process id="armyParallel" name="Army Parallel" isExecutable="true">
                    <startEvent id="start" name="Start"/>
                    <sequenceFlow id="f0" sourceRef="start" targetRef="fork"/>
                    <parallelGateway id="fork" name="Fork"/>
                    <sequenceFlow id="f1" sourceRef="fork" targetRef="waitA"/>
                    <sequenceFlow id="f2" sourceRef="fork" targetRef="waitB"/>
                    <intermediateCatchEvent id="waitA" name="Wait A">
                      <signalEventDefinition signalRef="Signal_a"/>
                    </intermediateCatchEvent>
                    <intermediateCatchEvent id="waitB" name="Wait B">
                      <signalEventDefinition signalRef="Signal_b"/>
                    </intermediateCatchEvent>
                    <sequenceFlow id="f3" sourceRef="waitA" targetRef="taskA"/>
                    <sequenceFlow id="f4" sourceRef="waitB" targetRef="taskB"/>
                    <userTask id="taskA" name="Task A" flowable:assignee="olivia"/>
                    <userTask id="taskB" name="Task B" flowable:assignee="olivia"/>
                    <sequenceFlow id="f5" sourceRef="taskA" targetRef="join"/>
                    <sequenceFlow id="f6" sourceRef="taskB" targetRef="join"/>
                    <parallelGateway id="join" name="Join"/>
                    <sequenceFlow id="f7" sourceRef="join" targetRef="end"/>
                    <endEvent id="end" name="End"/>
                  </process>
                </definitions>
                """;
    }

    private AbstractMockHttpServletRequestBuilder as(
            AbstractMockHttpServletRequestBuilder builder, String groups) {
        return builder.header("X-User", "olivia")
                .header("X-Tenant", tenant).header("X-Groups", groups);
    }

    private MvcResult perform(AbstractMockHttpServletRequestBuilder b)
            throws Exception {
        return mvc.perform(b).andReturn();
    }

    private JsonNode ok(AbstractMockHttpServletRequestBuilder b)
            throws Exception {
        MvcResult r = perform(b);
        assertThat(r.getResponse().getStatus())
                .as(r.getResponse().getContentAsString()).isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    private JsonNode postJson(String path, String body) throws Exception {
        return ok(as(post(path), INSPECTOR)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private MvcResult postRaw(String path, String body) throws Exception {
        return perform(as(post(path), INSPECTOR)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void saveDefinition(String type, String key, String xml)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("key", key);
        body.put("name", key);
        body.put("content", mapper.readTree("{}"));
        body.put("xml", xml);
        ok(as(post("/api/modeling/definitions"), DESIGNER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private JsonNode testRun(String key) throws Exception {
        return postJson("/api/inspect/test-runs",
                "{\"type\":\"process\",\"definitionKey\":\"" + key
                        + "\",\"variables\":{\"customerName\":\"Army\"}}");
    }

    @Test
    void suspendedVariablesSlashNamesAndEvaluateGuards()
            throws Exception {
        JsonNode detail = testRun("armySignal");
        String id = detail.path("id").asText();
        // runtime-3: slash name rejected cleanly at set time.
        MvcResult slash = postRaw(
                "/api/inspect/instances/process/" + id + "/variables",
                "{\"name\":\"army/slash\",\"value\":1}");
        assertThat(slash.getResponse().getStatus()).isEqualTo(400);
        assertThat(slash.getResponse().getContentAsString())
                .doesNotContain("<html");
        // runtime-1: pause, then set/delete are clean 409, not 500.
        postJson("/api/inspect/instances/process/" + id + "/step",
                "{\"action\":\"pause\"}");
        MvcResult set = postRaw(
                "/api/inspect/instances/process/" + id + "/variables",
                "{\"name\":\"customerName\",\"value\":\"X\"}");
        assertThat(set.getResponse().getStatus()).isEqualTo(409);
        assertThat(set.getResponse().getContentAsString())
                .contains("paused").doesNotContain("NeedsActive");
        MvcResult del = perform(as(delete(
                "/api/inspect/instances/process/" + id
                        + "/variables/customerName"), INSPECTOR));
        assertThat(del.getResponse().getStatus()).isEqualTo(409);
        postJson("/api/inspect/instances/process/" + id + "/step",
                "{\"action\":\"resume\"}");
        // adv-5: concatenated bracket class + unknown bean rejected.
        assertThat(postRaw("/api/inspect/instances/process/" + id
                + "/evaluate",
                "{\"expression\":\"${customerName['cla'+'ss']}\"}")
                .getResponse().getStatus()).isEqualTo(400);
        assertThat(postRaw("/api/inspect/instances/process/" + id
                + "/evaluate",
                "{\"expression\":\"${someBean}\"}")
                .getResponse().getStatus()).isEqualTo(400);
        JsonNode eval = postJson("/api/inspect/instances/process/" + id
                + "/evaluate",
                "{\"expression\":\"${customerName}\"}");
        assertThat(eval.path("value").asText()).isEqualTo("Army");
        // Blocked evaluate is audited (timeline carries failure row).
        JsonNode after = ok(as(get(
                "/api/inspect/instances/process/" + id), INSPECTOR));
        assertThat(after.path("timeline").toString())
                .contains("expression.evaluate");
        // adv-8: explicit variable totals.
        assertThat(after.has("variablesTotal")).isTrue();
        assertThat(after.path("variablesTruncated").asBoolean())
                .isFalse();
    }

    @Test
    void breakpointBreaksOnArrivalAndCompletedRejected()
            throws Exception {
        JsonNode detail = testRun("armySignal");
        String id = detail.path("id").asText();
        // Completed activity breakpoint is useless: 409.
        assertThat(postRaw("/api/inspect/instances/process/" + id
                + "/breakpoints", "{\"activityId\":\"start\"}")
                .getResponse().getStatus()).isEqualTo(409);
        postJson("/api/inspect/instances/process/" + id + "/breakpoints",
                "{\"activityId\":\"afterTask\"}");
        JsonNode waiting = ok(as(get(
                "/api/inspect/instances/process/" + id), INSPECTOR));
        String executionId = waiting.path("waitingEvents").get(0)
                .path("executionId").asText();
        JsonNode after = postJson(
                "/api/inspect/instances/process/" + id + "/trigger",
                "{\"kind\":\"signal\",\"name\":\"armyGo\","
                        + "\"executionId\":\"" + executionId + "\"}");
        // runtime-2: arrival at armed activity suspends.
        assertThat(after.path("status").asText())
                .isEqualTo("suspended");
        assertThat(after.path("breakpoints").get(0).path("hit")
                .asBoolean()).isTrue();
        assertThat(after.path("timeline").toString())
                .contains("breakpoint.hit");
    }

    @Test
    void triggerGuardsExactTargetPaginationAnd404s() throws Exception {
        // adv-3: huge page is an empty page, not 500.
        JsonNode page = ok(as(get(
                "/api/inspect/instances?page=2147483647&size=500"),
                INSPECTOR));
        assertThat(page.path("items").size()).isEqualTo(0);
        assertThat(page.has("truncated")).isTrue();
        // runtime-4/adv-6: unknown test model / definition are 404.
        assertThat(postRaw(
                "/api/inspect/test-models/army-nonexistent/run", "{}")
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(postRaw("/api/inspect/test-runs",
                "{\"type\":\"process\",\"definitionKey\":"
                        + "\"army-nonexistent\",\"variables\":{}}")
                .getResponse().getStatus()).isEqualTo(404);

        // adv-1: real (non-test) instance cannot be tagged/deleted.
        JsonNode started = ok(as(post(
                "/api/modeling/definitions/bpmn/armySignal/start"),
                DESIGNER).contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\":{}}"));
        String realId = started.path("processInstanceId").asText();
        assertThat(realId).isNotBlank();
        JsonNode detail = ok(as(get(
                "/api/inspect/instances/process/" + realId), INSPECTOR));
        String executionId = detail.path("waitingEvents").get(0)
                .path("executionId").asText();
        MvcResult tagged = postRaw(
                "/api/inspect/instances/process/" + realId + "/trigger",
                "{\"kind\":\"signal\",\"name\":\"armyGo\","
                        + "\"executionId\":\"" + executionId + "\","
                        + "\"variables\":{\"_inspectTestRun\":true}}");
        assertThat(tagged.getResponse().getStatus()).isEqualTo(400);
        JsonNode still = ok(as(get(
                "/api/inspect/instances/process/" + realId), INSPECTOR));
        assertThat(still.path("isTestRun").asBoolean()).isFalse();
        assertThat(perform(as(delete(
                "/api/inspect/instances/process/" + realId), INSPECTOR))
                .getResponse().getStatus()).isEqualTo(409);
        // adv-4: wrong signal name with a real executionId fails.
        assertThat(postRaw(
                "/api/inspect/instances/process/" + realId + "/trigger",
                "{\"kind\":\"signal\",\"name\":\"armyWrong\","
                        + "\"executionId\":\"" + executionId + "\"}")
                .getResponse().getStatus()).isEqualTo(409);

        // adv-4: parallel wait trigger without executionId is 409,
        // not a guessed branch.
        JsonNode parallel = testRun("armyParallel");
        String pid = parallel.path("id").asText();
        assertThat(postRaw("/api/inspect/instances/process/" + pid
                + "/trigger", "{\"kind\":\"trigger\"}")
                .getResponse().getStatus()).isEqualTo(409);
        // Exact signal still works without executionId (unambiguous).
        JsonNode moved = postJson(
                "/api/inspect/instances/process/" + pid + "/trigger",
                "{\"kind\":\"signal\",\"name\":\"armyA\"}");
        assertThat(moved.path("currentActivities").toString())
                .contains("taskA");
    }

    @Test
    void removeBreakpointChecksInstanceFirst() throws Exception {
        JsonNode detail = testRun("armySignal");
        String id = detail.path("id").asText();
        postJson("/api/inspect/instances/process/" + id + "/breakpoints",
                "{\"activityId\":\"afterTask\"}");
        // Unknown instance: 404 and breakpoint of real one untouched.
        assertThat(perform(as(delete(
                "/api/inspect/instances/process/army-missing"
                        + "/breakpoints/afterTask"), INSPECTOR))
                .getResponse().getStatus()).isEqualTo(404);
        JsonNode after = ok(as(get(
                "/api/inspect/instances/process/" + id), INSPECTOR));
        assertThat(after.path("breakpoints").size()).isEqualTo(1);
        JsonNode removed = ok(as(delete(
                "/api/inspect/instances/process/" + id
                        + "/breakpoints/afterTask"), INSPECTOR));
        assertThat(removed.path("breakpoints").size()).isEqualTo(0);
    }
}
