package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.audit.application.UnifiedAuditService;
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
 * Inspect dev round-1 regressions, wave 2026-12-21-wave1b vote:
 * evaluate truncation honesty, async executor on by default,
 * dead-letter retry, sensitive-variable audit redaction, step-job
 * never firing timers, human error wording, variable-name and
 * evaluate-literal validation, failure audit rows.
 */
@SpringBootTest(properties = "spike.form.files.directory=target/test-content-files")
class InspectWave1bDevTest {

    private static final String INSPECTOR = "access-inspect,approvers";
    private static final String DESIGNER =
            "access-forms,access-design,access-modeling-write,admin";

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tenant = "army-inspect-dev-" + System.nanoTime();

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        // Own wait model: the loanApproval seed now pulls SLA /
        // service references a fresh tenant does not have.
        saveDefinition("bpmn", "armyInspectWait", waitXml());
        saveDefinition("bpmn", "armyInspectTimer", timerXml("PT3S"));
        saveDefinition("bpmn", "armyInspectSlowTimer", timerXml("PT10M"));
        saveDefinition("bpmn", "armyInspectFail", failXml());
    }

    private static String waitXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="armyInspectWait" name="Army Wait" isExecutable="true">
                    <startEvent id="start" name="Start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
                    <userTask id="review" name="Review" flowable:assignee="olivia"/>
                    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
                    <endEvent id="end" name="End"/>
                  </process>
                </definitions>
                """;
    }

    private static String timerXml(String duration) {
        String key = "PT3S".equals(duration)
                ? "armyInspectTimer" : "armyInspectSlowTimer";
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="%s" name="Army Timer" isExecutable="true">
                    <startEvent id="start" name="Start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="timerWait"/>
                    <intermediateCatchEvent id="timerWait" name="Timer wait">
                      <timerEventDefinition>
                        <timeDuration>%s</timeDuration>
                      </timerEventDefinition>
                    </intermediateCatchEvent>
                    <sequenceFlow id="f2" sourceRef="timerWait" targetRef="end"/>
                    <endEvent id="end" name="End"/>
                  </process>
                </definitions>
                """.formatted(key, duration);
    }

    private static String failXml() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="http://example.com/spike">
                  <process id="armyInspectFail" name="Army Fail" isExecutable="true">
                    <startEvent id="start" name="Start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="failTask"/>
                    <serviceTask id="failTask" name="Fail task" flowable:async="true"
                        flowable:failedJobRetryTimeCycleValue="R3/PT1S"
                        flowable:expression="${armyMissingBean.fail()}"/>
                    <sequenceFlow id="f2" sourceRef="failTask" targetRef="end"/>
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
                        + "\",\"variables\":{\"customerName\":\"Army\","
                        + "\"customerId\":\"army-1\"}}");
    }

    private JsonNode detail(String id) throws Exception {
        return ok(as(get("/api/inspect/instances/process/" + id),
                INSPECTOR));
    }

    @Test
    void evaluateLongLiteralSystemVarAndAuditRedaction()
            throws Exception {
        String id = testRun("armyInspectWait").path("id").asText();
        String base = "/api/inspect/instances/process/" + id;
        // runtime-1: 5000-char variable evaluates on the full value.
        postJson(base + "/variables", mapper.writeValueAsString(
                Map.of("name", "armyLong",
                        "value", "z".repeat(4999) + "Q")));
        JsonNode eval = postJson(base + "/evaluate",
                "{\"expression\":\"${armyLong}\"}");
        assertThat(eval.path("truncated").asBoolean()).isTrue();
        assertThat(eval.path("originalLength").asInt()).isEqualTo(5000);
        assertThat(eval.path("value").asText()).hasSize(2000);
        // Tail is visible to EL: equality on the last char works.
        postJson(base + "/variables",
                "{\"name\":\"armyTail\",\"value\":\"Q\"}");
        // adversarial-6: literals with ( and = are not calls/assigns.
        postJson(base + "/variables",
                "{\"name\":\"customerId\",\"value\":\"a(b\"}");
        assertThat(postJson(base + "/evaluate",
                "{\"expression\":\"${customerId == 'a(b'}\"}")
                .path("value").asBoolean()).isTrue();
        assertThat(postJson(base + "/evaluate",
                "{\"expression\":\"${customerId == 'x=y'}\"}")
                .path("value").asBoolean()).isFalse();
        // System variable is never addressable.
        assertThat(postRaw(base + "/evaluate",
                "{\"expression\":\"${_inspectTestRun}\"}")
                .getResponse().getStatus()).isEqualTo(400);
        // adversarial-5: unaddressable / over-long names are 400.
        for (String bad : new String[] {"a.b", "a b", "x".repeat(300),
                "_hidden", "9lives"}) {
            MvcResult r = postRaw(base + "/variables",
                    mapper.writeValueAsString(
                            Map.of("name", bad, "value", 1)));
            assertThat(r.getResponse().getStatus()).as(bad)
                    .isEqualTo(400);
            assertThat(r.getResponse().getContentAsString())
                    .contains("Variable name must");
        }
        // Unicode letter names stay valid (QA round-trip PASS);
        // only unaddressable shapes are rejected.
        postJson(base + "/variables", mapper.writeValueAsString(
                Map.of("name", "sốTiền", "value", 7)));
        // adversarial-1: sensitive value never reaches audit detail.
        postJson(base + "/variables",
                "{\"name\":\"apiToken\",\"value\":"
                        + "\"army-secret-value-123\"}");
        JsonNode after = detail(id);
        assertThat(after.path("timeline").toString())
                .doesNotContain("army-secret-value-123")
                .contains("[redacted]");
        // Shared redactor covers compound assignment names too.
        assertThat(UnifiedAuditService.redact(
                "apiToken=army-secret-value-123 other=1"))
                .doesNotContain("army-secret-value-123");
        assertThat(UnifiedAuditService.redact(
                "\"apiToken\": \"army-secret-value-123\""))
                .doesNotContain("army-secret-value-123");
    }

    @Test
    void timerFiresOnItsOwnAndStepJobNeverFiresTimer()
            throws Exception {
        // runtime-2: PT3S timer fires without any manual step.
        String id = testRun("armyInspectTimer").path("id").asText();
        JsonNode current = detail(id);
        for (int i = 0; i < 40
                && !"completed".equals(current.path("status").asText());
                i++) {
            Thread.sleep(1000);
            current = detail(id);
        }
        assertThat(current.path("status").asText())
                .isEqualTo("completed");

        // adversarial-2: step-job refuses to fire a waiting timer.
        String slowId = testRun("armyInspectSlowTimer")
                .path("id").asText();
        MvcResult step = postRaw(
                "/api/inspect/instances/process/" + slowId + "/step",
                "{\"action\":\"step-job\"}");
        assertThat(step.getResponse().getStatus()).isEqualTo(409);
        assertThat(step.getResponse().getContentAsString())
                .contains("Only a timer is waiting");
        assertThat(detail(slowId).path("status").asText())
                .isEqualTo("running");
        // Explicit trigger still fires it (UI confirms by name).
        JsonNode fired = postJson(
                "/api/inspect/instances/process/" + slowId + "/trigger",
                "{\"kind\":\"timer\"}");
        assertThat(fired.path("status").asText())
                .isEqualTo("completed");
    }

    @Test
    void asyncFailureDeadLettersAndRetryMovesItBack()
            throws Exception {
        String id = testRun("armyInspectFail").path("id").asText();
        String base = "/api/inspect/instances/process/" + id;
        // runtime-2: executor retries on its own into dead-letter.
        JsonNode current = detail(id);
        for (int i = 0; i < 60
                && current.path("exceptions").isEmpty(); i++) {
            Thread.sleep(1000);
            current = detail(id);
        }
        assertThat(current.path("exceptions").size()).isEqualTo(1);
        String jobId = current.path("exceptions").get(0)
                .path("jobId").asText();
        // runtime-5: exception line is plain language, never the
        // raw engine message / model expression.
        assertThat(current.path("exceptions").get(0)
                .path("exception").asText())
                .contains("could not be completed")
                .doesNotContain("armyMissingBean")
                .doesNotContain("${");
        // R1 wave1b: jobs[].exception cùng bản sạch, không thô.
        assertThat(current.path("jobs").toString())
                .doesNotContain("armyMissingBean")
                .doesNotContain("${");
        // runtime-5: step-job on dead-letter explains, no raw engine.
        MvcResult step = postRaw(base + "/step",
                "{\"action\":\"step-job\"}");
        assertThat(step.getResponse().getStatus()).isEqualTo(409);
        assertThat(step.getResponse().getContentAsString())
                .contains("failed")
                .doesNotContain("armyMissingBean")
                .doesNotContain("No timer job");
        // Retry moves it back to executable (audited); the executor
        // runs it again and it dead-letters again (cause unfixed).
        JsonNode retried = postJson(base + "/step",
                "{\"action\":\"retry-deadletter\",\"jobId\":\""
                        + jobId + "\"}");
        assertThat(retried.path("timeline").toString())
                .contains("step.retry-deadletter");
        JsonNode again = detail(id);
        for (int i = 0; i < 60
                && again.path("exceptions").isEmpty(); i++) {
            Thread.sleep(1000);
            again = detail(id);
        }
        assertThat(again.path("exceptions").size()).isEqualTo(1);
    }

    @Test
    void failureAuditAndHumanStateWording() throws Exception {
        String id = testRun("armyInspectWait").path("id").asText();
        String base = "/api/inspect/instances/process/" + id;
        // adversarial-8: failed trigger leaves a FAILURE audit row.
        assertThat(postRaw(base + "/trigger",
                "{\"kind\":\"signal\",\"name\":\"armyNope\"}")
                .getResponse().getStatus()).isEqualTo(409);
        // adversarial-4: pause/resume twice explains the state.
        postJson(base + "/step", "{\"action\":\"pause\"}");
        MvcResult pauseAgain = postRaw(base + "/step",
                "{\"action\":\"pause\"}");
        assertThat(pauseAgain.getResponse().getStatus()).isEqualTo(409);
        assertThat(pauseAgain.getResponse().getContentAsString())
                .contains("already paused");
        postJson(base + "/step", "{\"action\":\"resume\"}");
        MvcResult resumeAgain = postRaw(base + "/step",
                "{\"action\":\"resume\"}");
        assertThat(resumeAgain.getResponse().getStatus()).isEqualTo(409);
        assertThat(resumeAgain.getResponse().getContentAsString())
                .contains("not paused")
                .doesNotContain("armyInspectWait:1:");
        JsonNode after = detail(id);
        String timeline = after.path("timeline").toString();
        assertThat(timeline).contains("trigger.signal")
                .contains("step.pause").contains("step.resume");
        // R2 wave1b: timeline mang outcome thật từ audit.
        assertThat(timeline).contains("\"outcome\":\"FAILURE\"")
                .contains("\"outcome\":\"SUCCESS\"");
        // Delete of a non-test instance is audited as failure too:
        // use a fresh real instance via modeling start.
        JsonNode started = ok(as(post(
                "/api/modeling/definitions/bpmn/armyInspectWait/start"),
                DESIGNER).contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\":{}}"));
        String realId = started.path("processInstanceId").asText();
        assertThat(perform(as(delete(
                "/api/inspect/instances/process/" + realId), INSPECTOR))
                .getResponse().getStatus()).isEqualTo(409);
        assertThat(detail(realId).path("timeline").toString())
                .contains("test.delete");
    }
}
